package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionTraceEvent.Kind
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionDetailTest {
    @Test fun cumulativeCostsBillCacheWritesAsInputAndCapacityUsesProjectedTokensFirst() {
        val usage = SessionUsage(uncachedInput = 80, cacheRead = 30, cacheWrite = 10, output = 12,
            pressureTokens = 5, projectedTokens = 95, contextWindow = 100)
        assertEquals(120L, usage.input)
        assertEquals(.25, usage.hitRate!!, 0.0)
        assertEquals("95%", sessionPercent(usage.fraction!!))
        assertEquals("<1%", sessionPercent(.003))
        assertNull(usage.copy(contextWindow = 0).fraction)
        assertEquals(5L, usage.copy(projectedTokens = null).contextTokens)
        assertEquals((90 * 2 + 30 * .1 + 12 * 5) / 1e6, TokenPricing("USD", 2.0, .1, 5.0).estimate(usage), 1e-9)
    }

    @Test fun readThenSuccessiveEditsUseTheUpdatedWindowAndCommandsInvalidateIt() {
        val read = ToolChatItem("r", "read", """{"file_path":"/root/workspace/test"}""", ToolStatus.SUCCEEDED,
            resultParts = listOf(TextPart("<content>\n8: A\n9: B\n10: C\n</content>")))
        fun edit(old: String, new: String) = ToolChatItem("e", "edit",
            JSONObject().put("path", "./test").put("old_string", old).put("new_string", new).toString(), ToolStatus.SUCCEEDED)
        val shell = ToolChatItem("sh", "bash", "{}", ToolStatus.SUCCEEDED)
        val change = sessionChanges(listOf(read, edit("B", "B1\nB2"), edit("C", "C2"), shell, edit("A", "A2")),
            emptyList()).single().change
        assertEquals(listOf(1, 2, 3), change.hunks.map { it.edit })
        assertEquals(listOf(9, 11, null), change.hunks.map { it.newStart })
        assertTrue(checkNotNull(change.unifiedPatch()).contains("@@ -9,1 +9,2 @@"))
        assertTrue(checkNotNull(change.unifiedPatch()).contains("@@ -11,1 +11,1 @@"))
        val duplicate = ToolChatItem("r", "read", """{"path":"test"}""", ToolStatus.SUCCEEDED,
            meta = mapOf("lines" to listOf(mapOf("number" to 1, "text" to "A"), mapOf("number" to 2, "text" to "A"))))
        assertNull(sessionChanges(listOf(duplicate, edit("A", "new")), emptyList()).single().change.hunks.single().newStart)
    }

    @Test fun wholeWriteLocatesMultipleHunksAndKeepsOldAndNewCoordinatesSeparate() {
        val tool = ToolChatItem("w", "write", """{"file_path":"p","content":"a\nb\nb2\nc\nd"}""", ToolStatus.SUCCEEDED,
            meta = mapOf("diffs" to listOf(mapOf("oldText" to "B", "newText" to "b\nb2"),
                mapOf("oldText" to "D", "newText" to "d"))))
        val change = sessionChanges(listOf(tool), emptyList()).single().change
        assertEquals(listOf(2 to 2, 4 to 5), change.hunks.map { it.oldStart to it.newStart })
        val insert = ToolChatItem("i", "str_replace_editor",
            """{"path":"p","command":"insert","insert_line":3,"new_str":"inserted"}""", ToolStatus.SUCCEEDED)
        assertEquals(4, chatFileChanges(insert).single().hunks.single().newStart)
    }

    @Test fun retryReasonsStayWithTheirStepAndBlankFailuresStillCount() {
        val first = listOf(
            SessionTraceEvent(Kind.Start, 1, 10, 1),
            SessionTraceEvent(Kind.Step, 2, 20, 1, 1),
            SessionTraceEvent(Kind.Retry, 3, 30, 1, 1),
            SessionTraceEvent(Kind.Retry, 4, 40, 1, 1, retryFailure = "429"),
        )
        val open = sessionTurnsOf(first).single().spans.single()
        assertEquals(2, open.retries)
        assertEquals(listOf("429"), open.retryFailures)
        val spans = sessionTurnsOf(first + listOf(
            SessionTraceEvent(Kind.Reply, 5, 50, 1, 1),
            SessionTraceEvent(Kind.Step, 6, 60, 1, 2),
            SessionTraceEvent(Kind.Retry, 7, 70, 1, 2, retryFailure = "timeout"),
            SessionTraceEvent(Kind.End, 8, 80, 1),
        )).single().spans
        assertEquals(2, spans.first().retries)
        assertEquals(listOf("429"), spans.first().retryFailures)
        assertTrue(spans.last().cutShort)
        assertEquals(listOf("timeout"), spans.last().retryFailures)
    }

    @Test fun tracesUseActualStartTimesAndCachedInputEvenForRepliesWithNoVisibleText() {
        val transcript = ChatTranscript()
        fun append(seq: Int, time: Int, type: String, data: String = "{}") {
            transcript.apply(SessionLogEvent.fromJson(JSONObject().put("seq", seq).put("time", time)
                .put("type", type).put("data", JSONObject(data).put("turn", 2).put("step", 1))))
        }
        append(5, 100, "turn/end") // a prior page has the start marker
        append(6, 200, "turn/start")
        append(7, 250, "step/start")
        append(8, 450, "assistant/attempt", """{"stream":[{"type":"reasoning-chunks","time0":400}]}""")
        append(9, 460, "llm/retry")
        append(10, 1400, "assistant/message", """{"message":{"role":"assistant","parts":[]},
            "stream":[{"type":"chunk","time":600,"chunk":{"type":"text-delta"}}],
            "usage":{"inputTokens":3,"cacheWriteTokens":2,"cacheReadTokens":5,
                "outputTokens":12,"totalTokens":999,"reasoningTokens":4}}""")
        append(11, 1500, "turn/end", """{"reason":{"kind":"completed"}}""")
        val turns = sessionTurnsOf(transcript.events.mapNotNull { it.traceInput() })
        val turn = turns.single()
        assertEquals(2, turn.turn)
        assertEquals(6, turn.startSeq)
        assertEquals(1300L, turn.durationMs)
        assertEquals("completed", turn.reason)
        assertEquals(1, turn.steps)
        assertEquals(250L, turn.spans.single().start)
        assertEquals(400L, turn.spans.single().firstToken)
        assertEquals(1, turn.spans.single().retries)
        assertEquals(10L, turn.usage.input)
        assertEquals(22L, turn.usage.total)
        assertEquals(4L, turn.usage.reasoning)
        assertEquals(0.5, turn.usage.cacheHitRate!!, 0.001)
        assertEquals(12.0, sessionSpeed(turns)!!, 0.001)
        assertEquals("1M", sessionTokenLabel(999_900))
        assertEquals("1:02:05", sessionClock(3_725_999))
    }

    @Test fun approvalAndQuestionWaitSeparateFromExecutionAndOpenStepsAreNotBilled() {
        val turns = sessionTurnsOf(listOf(
            SessionTraceEvent(Kind.Start, 1, 100, turn = 3),
            SessionTraceEvent(Kind.Call, 2, 150, step = 1, callId = "x", name = "read"),
            SessionTraceEvent(Kind.Ask, 3, 160, callId = "x", approvalId = "approval"),
            SessionTraceEvent(Kind.Answer, 4, 300, approvalId = "approval", outcome = ApprovalOutcome.ALLOWED_ONCE),
            SessionTraceEvent(Kind.Result, 5, 400, callId = "x", callSeq = 2),
            SessionTraceEvent(Kind.Call, 6, 400, step = 2, callId = "q", name = "ask_user_question"),
            SessionTraceEvent(Kind.Result, 7, 500, callId = "q"),
            SessionTraceEvent(Kind.Step, 8, 500, step = 3),
            SessionTraceEvent(Kind.Start, 9, 600, turn = 4),
        ))
        val previous = turns.first()
        assertEquals("interrupted", previous.reason)
        assertEquals(240L, previous.waitMs)
        assertEquals(300L, previous.spans.single { it.kind == SpanKind.Tool }.start)
        assertTrue(previous.spans.last().cutShort)
        assertEquals(0, previous.steps)
        assertTrue(turns.last().usage.isEmpty)
        assertNull(turns.last().end)
        assertNull(turns.last().spans.single().end)
        assertNull(sessionSpeed(turns))
    }

    @Test fun partialHistoryCannotBorrowANewerPromptAndNotesDoNotLeak() {
        val turns = sessionTurnsOf(listOf(
            SessionTraceEvent(Kind.Start, 5, 10), SessionTraceEvent(Kind.Start, 9, 20),
        ))
        val prompt = UserChatItem(10, 21, "<dsh-note>hidden\nvoice</dsh-note>\n test   this ", emptyList(), emptyList())
        val rows = SessionRows(listOf(prompt))
        assertNull(rows.prompt(turns.first(), turns.last().startSeq))
        assertSame(prompt, rows.prompt(turns.last(), null))
        assertEquals("test this", sessionPrompt(prompt.text))
    }

    @Test fun callsAreGroupedByStepAndDisambiguatedByDispatchAcrossTurns() {
        fun tool(seq: Int, path: String, status: ToolStatus = ToolStatus.SUCCEEDED) = ToolChatItem(
            "reused", "edit", """{"path":"$path","old_string":"before","new_string":"after"}""",
            status, callSeq = seq,
        )
        val turns = sessionTurnsOf(listOf(
            SessionTraceEvent(Kind.Start, 1, 1, 1),
            SessionTraceEvent(Kind.Call, 2, 2, 1, 1, name = "edit", callId = "reused"),
            SessionTraceEvent(Kind.End, 3, 3, 1),
            SessionTraceEvent(Kind.Start, 4, 4, 2),
            SessionTraceEvent(Kind.Call, 5, 5, 2, 1, name = "edit", callId = "reused"),
            SessionTraceEvent(Kind.End, 6, 6, 2),
        ))
        val tools = listOf(tool(2, "/root/workspace/lib/test.kt"), tool(5, "./lib/test.kt"),
            tool(9, "./other", ToolStatus.FAILED))
        val row = sessionChanges(tools, turns).single()
        assertEquals(setOf("lib/test.kt"), sessionChangedPaths(tools))
        assertEquals(2, row.edits)
        assertEquals(2, row.lastTurn)
        assertEquals(2, row.change.added)
        assertEquals(2, row.change.removed)
        assertEquals(2, row.change.hunks.size)
        assertSame(tools.first(), SessionRows(tools).tool(turns.first().spans.single()))
        val span = turns.first().spans.single()
        val groups = sessionSpanGroups(listOf(span, span, span, span.copy(step = 2), span.copy(end = null)))
        assertEquals(listOf(3, 1, 1), groups.map { it.size })
    }

    @Test fun agentSessionChangesAttributesEachFileToItsLatestTurnBoundary() {
        fun edit(seq: Int, id: String, path: String) = ToolChatItem(
            id, "edit", """{"file_path":"$path","old_string":"a","new_string":"b"}""",
            ToolStatus.SUCCEEDED, seq = seq,
        )
        val turns = listOf(
            AgentTurnBoundary(turn = 1, startSeq = 2, start = 100L, endSeq = 5, end = 200L, reason = "completed"),
            AgentTurnBoundary(turn = 2, startSeq = 10, start = 300L, endSeq = null, end = null),
            AgentTurnBoundary(turn = 3, startSeq = 15, start = 400L, endSeq = null, end = null),
        )
        val tools = listOf(
            edit(1, "pre", "before.kt"),
            edit(3, "t1", "repeat.kt"),
            edit(7, "gap", "between.kt"),
            edit(12, "t2", "unclosed.kt"),
            edit(16, "t3a", "repeat.kt"),
            edit(18, "t3b", "running.kt"),
        )
        val byPath = agentSessionChanges(tools, turns).associateBy { it.change.path }
        assertNull(byPath.getValue("before.kt").lastTurn)
        assertNull(byPath.getValue("between.kt").lastTurn)
        assertEquals(2, byPath.getValue("unclosed.kt").lastTurn)
        assertEquals(2, byPath.getValue("repeat.kt").edits)
        assertEquals(3, byPath.getValue("repeat.kt").lastTurn)
        assertEquals(3, byPath.getValue("running.kt").lastTurn)
    }

    @Test fun acpStructuredDiffsOnCustomToolNamesAndClaudeReadLinesLocateEdits() {
        val turns = listOf(
            AgentTurnBoundary(turn = 1, startSeq = 1, start = 10L, endSeq = 10, end = 20L, reason = "completed"),
            AgentTurnBoundary(turn = 2, startSeq = 11, start = 30L, endSeq = null, end = null),
        )
        val read = ToolChatItem(
            "r1", "read", """{"file_path":"a.txt"}""", ToolStatus.SUCCEEDED, seq = 2,
            meta = mapOf("lines" to listOf(mapOf("number" to 5, "text" to "old"))),
        )
        val edit = ToolChatItem(
            "e1", "edit", """{"file_path":"a.txt","old_string":"old","new_string":"new"}""",
            ToolStatus.SUCCEEDED, seq = 4,
        )
        val acpWrite = ToolChatItem(
            "w1", "Write file", "{}", ToolStatus.SUCCEEDED, seq = 12,
            meta = mapOf("diffs" to listOf(mapOf("path" to "n.txt", "oldText" to null, "newText" to "hello"))),
        )
        val after = ToolChatItem(
            "e2", "edit", """{"file_path":"a.txt","old_string":"new","new_string":"final"}""",
            ToolStatus.SUCCEEDED, seq = 14,
        )
        val byPath = agentSessionChanges(listOf(read, edit, acpWrite, after), turns).associateBy { it.change.path }
        val edited = byPath.getValue("a.txt")
        assertEquals(2, edited.edits)
        assertEquals(2, edited.lastTurn)
        assertEquals(listOf(5, null), edited.change.hunks.map { it.newStart })
        val created = byPath.getValue("n.txt")
        assertEquals(2, created.lastTurn)
        assertEquals(1, created.change.added)
        assertEquals(0, created.change.removed)
    }
}

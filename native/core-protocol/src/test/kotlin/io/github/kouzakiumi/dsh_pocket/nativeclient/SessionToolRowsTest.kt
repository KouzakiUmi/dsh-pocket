package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Durable tool and notice rows through [SessionRows], checked against the
 * native transcript and expected display values. Text parts concatenate, non-text parts never
 * enter `resultText`, duplicate provider call IDs stay distinct by dispatch
 * sequence, and notices keep their display-only fields.
 */
class SessionToolRowsTest {
    private fun event(seq: Int, type: String, data: JSONObject): JSONObject = JSONObject()
        .put("type", "event")
        .put(
            "event",
            JSONObject().put("type", type).put("seq", seq).put("time", 1_000L + seq).put("data", data),
        )

    private fun textPart(text: String) = JSONObject().put("type", "text").put("text", text)

    private fun imagePart() = JSONObject().put("type", "image").put(
        "attachment",
        JSONObject().put("attachmentId", "img").put("mediaType", "image/png").put("bytes", 99)
            .put("data", "private-image-bytes").put("path", "/private/image.png"),
    )

    private fun filePart() = JSONObject().put("type", "file").put(
        "attachment",
        JSONObject().put("attachmentId", "file").put("name", "secret.txt").put("path", "/private/secret.txt"),
    )

    private fun reasoningPart(text: String) = JSONObject().put("type", "reasoning").put("text", text)

    private fun unknownPart(text: String) = JSONObject().put("type", "tool-addition").put("text", text)
        .put("secret", "private-unknown")

    private fun user(seq: Int, text: String): JSONObject = event(
        seq,
        "user/message",
        JSONObject()
            .put("id", "u$seq")
            .put("role", "user")
            .put("content", JSONArray().put(textPart(text)))
            .put("source", JSONObject().put("kind", "user")),
    )

    private fun assistantToolCall(
        seq: Int,
        callId: String,
        arguments: String = "{}",
        name: String = "probe",
        step: Int = seq,
    ): JSONObject = event(
        seq,
        "assistant/message",
        JSONObject().put("turn", 1).put("step", step).put(
            "message",
            JSONObject().put("id", "m$seq").put("role", "assistant")
                .put(
                    "content",
                    JSONArray().put(
                        JSONObject().put("type", "tool-call").put("id", callId)
                            .put("name", name).put("arguments", arguments),
                    ),
                )
                .put("source", JSONObject().put("kind", "model")),
        ),
    )

    private fun toolCall(
        seq: Int,
        callId: String,
        name: String = "probe",
        arguments: String = "{}",
        phoneRunId: String? = null,
    ): JSONObject {
        val data = JSONObject().put("turn", 1).put("step", 1)
            .put("callId", callId).put("name", name).put("arguments", arguments)
        if (phoneRunId != null) data.put("phoneRunId", phoneRunId)
        return event(seq, "tool/call", data)
    }

    private fun toolResult(
        seq: Int,
        callId: String,
        content: JSONArray,
        isError: Boolean = false,
        callSeq: Int? = null,
        error: JSONObject? = null,
        meta: JSONObject? = null,
    ): JSONObject {
        val data = JSONObject().put("turn", 1).put("step", 1).put(
            "message",
            JSONObject().put("id", "result-$seq").put("role", "tool").put("toolCallId", callId)
                .put("isError", isError).put("content", content),
        )
        if (error != null) data.put("error", error)
        if (meta != null) data.put("meta", meta)
        val record = event(seq, "tool/result", data)
        if (callSeq != null) {
            record.getJSONObject("event").put("sourceEventSeqs", JSONArray().put(callSeq))
        }
        return record
    }

    private fun subagentSettled(
        seq: Int,
        texts: List<String>,
        sender: String? = null,
        summary: String? = null,
    ): JSONObject {
        val content = JSONArray()
        texts.forEach { content.put(textPart(it)) }
        val source = JSONObject().put("kind", "subagent-settled")
        if (sender != null) source.put("senderSessionId", sender)
        if (summary != null) source.put("summary", summary)
        return event(
            seq,
            "user/message",
            JSONObject().put("id", "notice-$seq").put("role", "user")
                .put("content", content).put("source", source),
        )
    }

    private fun sessionAutoResume(seq: Int): JSONObject = event(
        seq,
        "user/message",
        JSONObject().put("id", "resume-$seq").put("role", "user")
            .put("content", JSONArray().put(textPart("synthetic resume context")))
            .put("source", JSONObject().put("kind", "session-auto-resume")),
    )

    private fun turnEnd(seq: Int, reason: JSONObject): JSONObject =
        event(seq, "turn/end", JSONObject().put("turn", 1).put("reason", reason))

    private fun snapshot(vararg records: JSONObject, revision: Int = 0): JSONObject = JSONObject()
        .put("type", "snapshot")
        .put("header", JSONObject().put("id", "s").put("createdAt", 0))
        .put("cursor", records.size - 1)
        .put("records", JSONArray().also { array -> records.forEach(array::put) })
        .put("hasMore", false)
        .put("assistantStream", JSONObject().put("revision", revision))

    private fun follow(records: List<JSONObject>): SessionFollow {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(*records.toTypedArray())))
        return follow
    }

    private fun incrementalFollow(records: List<JSONObject>): SessionFollow {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot()))
        for (record in records) {
            assertEquals(SessionFollow.Result.APPLIED, epoch.accept(record))
        }
        return follow
    }

    private fun rows(follow: SessionFollow): Map<String, Any> =
        checkNotNull(SessionRows.snapshot(7, "s", follow.transcript, follow.revision ?: 0, follow.ready))

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any>.items(): List<Map<String, Any?>> = get("items") as List<Map<String, Any?>>

    private fun toolItems(follow: SessionFollow): List<ToolChatItem> =
        follow.transcript.items.filterIsInstance<ToolChatItem>()

    private fun noticeItems(follow: SessionFollow): List<NoticeChatItem> =
        follow.transcript.items.filterIsInstance<NoticeChatItem>()

    // Keep the full list cold until after the bounded read. The small rows
    // here fit the text budget, so only the row count can shift the window.
    private fun checkedSuffix(follow: SessionFollow): List<Map<String, Any?>> {
        val window = rows(follow)
        val full = follow.transcript.items
        val suffix = full.takeLast(SessionRows.MAX_ROWS)
        assertEquals(full.size, window["totalLength"])
        assertEquals(full.size - suffix.size, window["windowStart"])
        assertEquals(suffix.map { it.key }, window.items().map { it["key"] })
        return window.items()
    }

    @Test
    fun pendingApprovalFollowsTheOnlyUnresolvedCallAcrossTheWindowBoundary() {
        val follow = follow(buildList {
            add(toolCall(0, "same"))
            for (seq in 1..500) add(user(seq, "pad"))
            add(toolCall(501, "same"))
        })
        val transcript = follow.transcript
        transcript.apply(ApprovalRequestedEvent(ApprovalRequest("ask", "s", "probe", callId = "same")))
        val ambiguous = checkedSuffix(follow).last()
        assertEquals("tool-call:501:same", ambiguous["key"])
        assertEquals("RUNNING", ambiguous["status"])

        val late = toolResult(502, "same", JSONArray().put(textPart("old")), callSeq = 0)
        transcript.apply(SessionLogEvent.fromJson(late.getJSONObject("event")))
        val pending = checkedSuffix(follow).last()
        assertEquals("AWAITING_APPROVAL", pending["status"])
        assertEquals("", pending["resultText"])
        assertEquals("old", (transcript.items.first() as ToolChatItem).resultText)
        transcript.apply(HostRequestCancelledEvent("ask"))
        assertEquals("RUNNING", checkedSuffix(follow).last()["status"])
        assertEquals("AWAITING_APPROVAL", pending["status"])
    }

    @Test
    fun lateDispatchReusesTheDeclarationOutsideTheWindow() {
        val follow = follow(buildList {
            add(assistantToolCall(0, "same"))
            for (seq in 1..500) add(user(seq, "pad"))
            add(toolCall(501, "same"))
            add(toolResult(502, "same", JSONArray().put(textPart("old"))))
        })
        assertFalse(checkedSuffix(follow).any { it["type"] == "tool" })
        assertEquals("old", toolItems(follow).single().resultText)
        follow.transcript.apply(SessionLogEvent.fromJson(toolCall(503, "same").getJSONObject("event")))
        val next = checkedSuffix(follow).last()
        assertEquals("tool-call:503:same", next["key"])
        assertEquals("", next["resultText"])
    }

    @Test
    fun largeLateResultShiftsTheTextWindowWithoutAddingAToolRow() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        val records = (1..3).map { user(it, "x".repeat(60_000)) } + toolCall(4, "large")
        val frame = snapshot(*records.toTypedArray()).put("cursor", 4).put("hasMore", true)
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(frame))
        assertEquals(0, rows(follow)["windowStart"])

        val late = toolResult(5, "large", JSONArray().put(textPart("y".repeat(60_001))), callSeq = 4)
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(late))
        val updated = rows(follow)
        assertEquals(4, updated["totalLength"])
        assertEquals(1, updated["windowStart"])
        assertEquals(listOf("u2", "u3", "tool-call:4:large"), updated.items().map { it["key"] })
        assertEquals(true, updated.items().last()["resultTruncated"])

        val older = SessionLogEvent.fromJson(user(0, "older").getJSONObject("event"))
        follow.transcript.prependHistory(HistoryPage(listOf(older), false))
        val paged = rows(follow)
        assertEquals(5, paged["cursor"])
        assertEquals(2, paged["windowStart"])
        assertEquals(updated.items(), paged.items())
    }

    @Test
    fun prependingTheMissingDispatchMovesItsResultOutOfTheDraftWindow() {
        val follow = SessionFollow("s")
        val records = (2..500).map { user(it, "pad") } +
            toolResult(501, "old", JSONArray().put(textPart("done")), callSeq = 0)
        val frame = snapshot(*records.toTypedArray()).put("cursor", 501).put("hasMore", true)
        assertEquals(SessionFollow.Result.APPLIED, follow.begin().accept(frame))
        val transcript = follow.transcript
        transcript.apply(AssistantStreamStarted("live", 1, turn = 2, step = 1, startedAfterSeq = 501))
        transcript.apply(AssistantChunkEvent("live", 2, 0, 0L, TextDeltaChunk(0, "draft")))
        assertEquals(listOf("told", "m2.1"), checkedSuffix(follow).takeLast(2).map { it["key"] })

        val older = listOf(toolCall(0, "old"), user(1, "earlier"))
        transcript.prependHistory(HistoryPage(older.map { SessionLogEvent.fromJson(it.getJSONObject("event")) }, false))
        val visible = checkedSuffix(follow)
        assertEquals("u2", visible.first()["key"])
        assertEquals("m2.1", visible.last()["key"])
        assertFalse(visible.any { it["type"] == "tool" })
        assertEquals("done", (transcript.items.first() as ToolChatItem).resultText)
        val window = rows(follow)
        assertEquals(501, window["cursor"])
        assertEquals(501, window["durableLength"])
        assertEquals(2, window["windowStart"])
    }

    @Test
    fun multipleTextShardsJoinAndNonTextPartsStayOutOfResultText() {
        val content = JSONArray()
            .put(textPart("alpha"))
            .put(imagePart())
            .put(reasoningPart("hidden-reasoning"))
            .put(textPart("\nβ"))
            .put(filePart())
            .put(unknownPart("private-unknown"))
            .put(textPart(""))
            .put(JSONObject().put("type", "text").put("text", 5))
            .put(textPart("omega"))
        val records = listOf(
            toolCall(0, "call"),
            toolResult(
                1,
                "call",
                content,
                callSeq = 0,
                meta = JSONObject().put("diff", "private-meta").put("session", "private-session"),
            ),
        )
        val follow = follow(records)
        val transcriptTool = toolItems(follow).single()
        assertEquals("alpha\nβomega", transcriptTool.resultText)
        assertEquals(ToolStatus.SUCCEEDED, transcriptTool.status)

        val rows = rows(follow)
        val tool = rows.items().single()
        assertEquals(
            setOf("type", "key", "callId", "name", "arguments", "status", "resultText", "seq", "callSeq"),
            tool.keys,
        )
        assertEquals("tool", tool["type"])
        assertEquals("tool-call:0:call", tool["key"])
        assertEquals("call", tool["callId"])
        assertEquals("probe", tool["name"])
        assertEquals("{}", tool["arguments"])
        assertEquals("SUCCEEDED", tool["status"])
        assertEquals(transcriptTool.resultText, tool["resultText"])
        assertEquals(0, tool["seq"])
        assertEquals(0, tool["callSeq"])
        assertFalse(tool.containsKey("resultTruncated"))
        assertFalse(tool.containsKey("argumentsTruncated"))
        val serialized = rows.toString()
        for (sensitive in listOf(
            "private-image-bytes",
            "/private/image.png",
            "hidden-reasoning",
            "secret.txt",
            "/private/secret.txt",
            "private-unknown",
            "private-meta",
            "private-session",
        )) {
            assertFalse("row leaked $sensitive", serialized.contains(sensitive))
        }

        val empty = follow(
            listOf(toolCall(0, "empty"), toolResult(1, "empty", JSONArray().put(imagePart()), callSeq = 0)),
        )
        val emptyTool = rows(empty).items().single()
        assertEquals("", emptyTool["resultText"])
        assertFalse(emptyTool.containsKey("resultTruncated"))
        assertEquals("", toolItems(empty).single().resultText)
    }

    @Test
    fun toolResultTruncationSpansTextShardsAndIgnoresNonTextPayloads() {
        val limit = SessionRows.MAX_FIELD_UTF16
        val prefixLength = limit - SessionRows.TRUNCATION_MARKER.length

        val exactShards = listOf(
            textPart("a".repeat(10_000)),
            imagePart(),
            textPart("b".repeat(25_000)),
            reasoningPart("r".repeat(limit + 100)),
            textPart("c".repeat(25_000)),
        )
        val exactRecords = listOf(
            toolCall(0, "exact"),
            toolResult(1, "exact", JSONArray().also { parts -> exactShards.forEach(parts::put) }, callSeq = 0),
        )
        val exactFollow = follow(exactRecords)
        val exactText = toolItems(exactFollow).single().resultText
        assertEquals(limit, exactText.length)
        val exactTool = rows(exactFollow).items().single()
        assertEquals(exactText, exactTool["resultText"])
        assertEquals(limit, (exactTool["resultText"] as String).length)
        assertFalse(exactTool.containsKey("resultTruncated"))

        val first = "h".repeat(100)
        val longShard = "x".repeat(limit + 50_000)
        val overParts = listOf(
            textPart(first),
            imagePart(),
            textPart(longShard),
            unknownPart("u".repeat(limit)),
            textPart(" TAIL-SHARD"),
        )
        val overRecords = listOf(
            toolCall(0, "over"),
            toolResult(1, "over", JSONArray().also { parts -> overParts.forEach(parts::put) }, callSeq = 0),
        )
        val overFollow = follow(overRecords)
        val fullText = toolItems(overFollow).single().resultText
        assertEquals(first.length + longShard.length + " TAIL-SHARD".length, fullText.length)
        val rows = rows(overFollow)
        assertEquals(0, rows["windowStart"])
        assertEquals(false, rows["truncated"])
        val overTool = rows.items().single()
        assertEquals(true, overTool["resultTruncated"])
        val projected = overTool["resultText"] as String
        assertEquals(limit, projected.length)
        assertTrue(projected.endsWith(SessionRows.TRUNCATION_MARKER))
        assertEquals(fullText.take(prefixLength) + SessionRows.TRUNCATION_MARKER, projected)
        assertTrue(projected.startsWith(first))
        val serialized = rows.toString()
        assertFalse(serialized.contains("TAIL-SHARD"))
        assertFalse(serialized.contains("private-image-bytes"))
        assertFalse(serialized.contains("r".repeat(limit + 1)))
    }

    @Test
    fun noticesAndRetryRowsMatchTheTranscript() {
        val error = JSONObject().put("message", "boom").put("code", "E_FAIL").put("status", 503)
            .put("detail", "private-error-detail")
        val records = listOf(
            user(0, "hello"),
            turnEnd(1, JSONObject().put("kind", "completed")),
            event(
                2,
                "llm/retry",
                JSONObject().put("turn", 1).put("step", 1).put("retry", 2).put("maxRetries", 3)
                    .put(
                        "failure",
                        JSONObject().put("message", "rate limited").put("code", "RATE_LIMIT")
                            .put("status", 429).put("raw", "private-failure-raw"),
                    ),
            ),
            event(3, "llm/retry", JSONObject().put("turn", 1).put("step", 1).put("retry", 1)),
            subagentSettled(4, listOf("", "Summary", "Body one", "", "Body two"), sender = "child-1"),
            subagentSettled(5, emptyList(), summary = "Raw summary"),
            sessionAutoResume(6),
            turnEnd(7, JSONObject().put("kind", "aborted").put("reason", JSONObject().put("kind", "user"))),
            turnEnd(8, JSONObject().put("kind", "error").put("error", error)),
            turnEnd(9, JSONObject().put("kind", "error")),
            turnEnd(10, JSONObject().put("kind", "max-tokens")),
            turnEnd(11, JSONObject().put("kind", "blocked")),
            turnEnd(12, JSONObject().put("kind", "interrupted")),
            turnEnd(13, JSONObject().put("kind", "forked")),
        )
        val follow = follow(records)
        val notices = noticeItems(follow)
        assertEquals(11, notices.size)
        assertEquals(
            listOf("n2", "n3", "n4", "n5", "n6", "n7", "n8", "n9", "n10", "n11", "n12"),
            notices.map { it.key },
        )
        assertEquals(
            listOf(
                "retry", "retry", "subagent-settled", "subagent-settled", "session-auto-resume",
                "aborted", "error", "error", "max-tokens", "blocked", "interrupted",
            ),
            notices.map { it.kind },
        )

        val rows = rows(follow).items()
        assertEquals(12, rows.size)
        assertEquals(
            listOf("u0", "n2", "n3", "n4", "n5", "n6", "n7", "n8", "n9", "n10", "n11", "n12"),
            rows.map { it["key"] },
        )
        assertEquals(
            listOf("user") + List(11) { "notice" },
            rows.map { it["type"] },
        )

        val byKey = rows.drop(1).associateBy { it["key"] as String }
        fun notice(
            key: String,
            kind: String,
            text: String,
            details: String? = null,
            sender: String? = null,
            failure: Map<String, Any?>? = null,
        ) {
            val row = byKey.getValue(key)
            val seq = key.drop(1).toInt()
            assertEquals(seq, row["seq"])
            assertEquals(kind, row["kind"])
            assertEquals(text, row["text"])
            if (details == null) assertFalse(row.containsKey("details")) else assertEquals(details, row["details"])
            if (sender == null) {
                assertFalse(row.containsKey("senderSessionId"))
            } else {
                assertEquals(sender, row["senderSessionId"])
            }
            if (failure == null) assertFalse(row.containsKey("failure")) else assertEquals(failure, row["failure"])
            assertFalse(row.containsKey("textTruncated"))
            assertFalse(row.containsKey("detailsTruncated"))
        }
        notice("n2", "retry", "Retrying model request (2/3): rate limited", failure = mapOf(
            "code" to "RATE_LIMIT", "message" to "rate limited", "status" to 429,
        ))
        notice("n3", "retry", "Retrying model request (1)")
        notice("n4", "subagent-settled", "Summary", details = "Body one\n\nBody two", sender = "child-1")
        notice("n5", "subagent-settled", "Raw summary")
        notice("n6", "session-auto-resume", "")
        notice("n7", "aborted", "Stopped")
        notice("n8", "error", "boom", failure = mapOf(
            "code" to "E_FAIL", "message" to "boom", "status" to 503,
        ))
        notice("n9", "error", "The turn failed")
        notice("n10", "max-tokens", "Output token limit reached")
        notice("n11", "blocked", "Turn blocked")
        notice("n12", "interrupted", "Interrupted (Host restarted)")
        assertFalse(rows.toString().contains("private-error-detail"))
        assertFalse(rows.toString().contains("private-failure-raw"))

        for (row in rows.drop(1)) {
            val item = notices.single { it.key == row["key"] }
            assertEquals(item.seq, row["seq"])
            assertEquals(item.kind, row["kind"])
            assertEquals(item.text, row["text"])
            assertEquals(item.details, row["details"])
            assertEquals(item.senderSessionId, row["senderSessionId"])
            val failure = row["failure"] as? Map<*, *>
            assertEquals(item.failure?.code, failure?.get("code"))
            assertEquals(item.failure?.message, failure?.get("message"))
            assertEquals(item.failure?.status, failure?.get("status"))
        }
    }

    @Test
    fun duplicateCallIdsKeepDistinctDispatchRowsAndResults() {
        val records = listOf(
            event(0, "turn/start", JSONObject().put("turn", 1)),
            assistantToolCall(1, "dup", arguments = "{\"n\":1}", step = 1),
            toolCall(2, "dup", arguments = "{\"n\":1}"),
            toolResult(3, "dup", JSONArray().put(textPart("first")), callSeq = 2),
            assistantToolCall(4, "dup", arguments = "{\"n\":2}", step = 2),
            toolCall(5, "dup", arguments = "{\"n\":2}"),
            toolResult(
                6,
                "dup",
                JSONArray().put(textPart("sec")).put(textPart("ond")),
                isError = true,
                callSeq = 5,
                error = JSONObject().put("name", "ProbeError").put("code", "E_BAD").put("reason", "bad")
                    .put("private", "private-error-field"),
            ),
        )
        val follow = follow(records)
        val transcriptTools = toolItems(follow)
        assertEquals(listOf("tool-call:2:dup", "tool-call:5:dup"), transcriptTools.map { it.key })
        assertEquals(
            listOf("first", "second"),
            transcriptTools.map { it.resultText },
        )
        assertEquals(listOf(1, 4), transcriptTools.map { it.seq })
        assertEquals(listOf(2, 5), transcriptTools.map { it.callSeq })

        val rows = rows(follow).items()
        assertEquals(2, rows.size)
        assertEquals(listOf("tool-call:2:dup", "tool-call:5:dup"), rows.map { it["key"] })
        assertEquals(listOf("first", "second"), rows.map { it["resultText"] })
        assertEquals(listOf("SUCCEEDED", "FAILED"), rows.map { it["status"] })
        assertEquals(listOf(1, 4), rows.map { it["seq"] })
        assertEquals(listOf(2, 5), rows.map { it["callSeq"] })
        assertEquals(listOf("{\"n\":1}", "{\"n\":2}"), rows.map { it["arguments"] })
        assertFalse(rows[0].containsKey("failure"))
        assertEquals(
            mapOf("name" to "ProbeError", "code" to "E_BAD", "reason" to "bad"),
            rows[1]["failure"],
        )
        assertFalse(rows.toString().contains("private-error-field"))

        for ((index, row) in rows.withIndex()) {
            val item = transcriptTools[index]
            assertEquals(item.callId, row["callId"])
            assertEquals(item.name, row["name"])
            assertEquals(item.status.name, row["status"])
            assertEquals(item.resultText, row["resultText"])
            val failure = row["failure"] as? Map<*, *>
            assertEquals(item.failure?.name, failure?.get("name"))
            assertEquals(item.failure?.code, failure?.get("code"))
            assertEquals(item.failure?.reason, failure?.get("reason"))
        }

        val incremental = incrementalFollow(records)
        assertEquals(rows, rows(incremental).items())
        assertEquals(transcriptTools.map { it.key }, toolItems(incremental).map { it.key })
    }

    @Test
    fun legacyAndStaleResultsNeverSettleTheWrongDuplicateCall() {
        val records = listOf(
            event(0, "turn/start", JSONObject().put("turn", 1)),
            toolCall(1, "same", arguments = "{\"n\":1}"),
            toolCall(2, "same", arguments = "{\"n\":2}"),
            toolResult(3, "same", JSONArray().put(textPart("legacy-latest"))),
            toolResult(4, "same", JSONArray().put(textPart("late-first")), callSeq = 1),
            toolResult(5, "same", JSONArray().put(textPart("stale-missing-call")), callSeq = 99),
        )
        val follow = follow(records)
        val transcriptTools = toolItems(follow)
        assertEquals(listOf("tool-call:1:same", "tool-call:2:same"), transcriptTools.map { it.key })
        assertEquals(listOf("late-first", "legacy-latest"), transcriptTools.map { it.resultText })
        assertEquals(listOf(1, 2), transcriptTools.map { it.seq })
        assertEquals(listOf(1, 2), transcriptTools.map { it.callSeq })
        assertTrue(transcriptTools.all { it.status == ToolStatus.SUCCEEDED })

        val rows = rows(follow).items()
        assertEquals(listOf("tool-call:1:same", "tool-call:2:same"), rows.map { it["key"] })
        assertEquals(listOf("late-first", "legacy-latest"), rows.map { it["resultText"] })
        assertEquals(listOf(1, 2), rows.map { it["seq"] })
        assertEquals(listOf(1, 2), rows.map { it["callSeq"] })
        assertEquals(listOf("SUCCEEDED", "SUCCEEDED"), rows.map { it["status"] })
        assertFalse(rows.toString().contains("stale-missing-call"))

        val orphan = follow(listOf(
            event(0, "turn/start", JSONObject().put("turn", 1)),
            toolResult(1, "orphan", JSONArray().put(textPart("orphan-text")), callSeq = 9),
        ))
        val orphanTool = toolItems(orphan).single()
        assertEquals("torphan", orphanTool.key)
        assertEquals("tool", orphanTool.name)
        assertEquals("", orphanTool.arguments)
        assertEquals(1, orphanTool.seq)
        assertEquals(null, orphanTool.callSeq)
        assertEquals("orphan-text", orphanTool.resultText)
        assertEquals(ToolStatus.SUCCEEDED, orphanTool.status)
        val orphanRow = rows(orphan).items().single()
        assertEquals("torphan", orphanRow["key"])
        assertEquals("tool", orphanRow["name"])
        assertEquals("", orphanRow["arguments"])
        assertEquals(1, orphanRow["seq"])
        assertFalse(orphanRow.containsKey("callSeq"))
        assertEquals("orphan-text", orphanRow["resultText"])
        assertEquals("SUCCEEDED", orphanRow["status"])
    }

    @Test
    fun duplicatePhoneTaskCallIdsKeepSeparateApprovals() {
        val ambiguous = listOf(
            event(0, "turn/start", JSONObject().put("turn", 1)),
            toolCall(1, "same", name = "mcp__phone__task", arguments = "{\"run\":1}", phoneRunId = "run-1"),
            toolCall(2, "same", name = "mcp__phone__task", arguments = "{\"run\":2}", phoneRunId = "run-2"),
            event(3, "approval/asked", JSONObject().put("id", "ask").put("callId", "same")),
            event(4, "approval/decided", JSONObject().put("id", "ask").put("outcome", "rejected")),
            toolResult(5, "same", JSONArray().put(textPart("one")), callSeq = 1),
            toolResult(6, "same", JSONArray().put(textPart("two")), isError = true, callSeq = 2),
            toolResult(7, "same", JSONArray().put(textPart("late-legacy"))),
        )
        val ambiguousFollow = follow(ambiguous)
        val transcriptTools = toolItems(ambiguousFollow)
        assertEquals(listOf("phone-call:1:same", "phone-call:2:same"), transcriptTools.map { it.key })
        assertEquals(listOf("run-1", "run-2"), transcriptTools.map { it.phoneRunId })
        assertEquals(listOf(1, 2), transcriptTools.map { it.seq })
        assertEquals(listOf(1, 2), transcriptTools.map { it.callSeq })
        assertEquals(listOf("one", "two"), transcriptTools.map { it.resultText })
        assertEquals(listOf(ToolStatus.SUCCEEDED, ToolStatus.FAILED), transcriptTools.map { it.status })
        assertTrue(transcriptTools.all { it.approvalOutcome == null })

        val ambiguousRows = rows(ambiguousFollow).items()
        assertEquals(listOf("phone-call:1:same", "phone-call:2:same"), ambiguousRows.map { it["key"] })
        assertEquals(listOf("run-1", "run-2"), ambiguousRows.map { it["phoneRunId"] })
        assertEquals(listOf(1, 2), ambiguousRows.map { it["seq"] })
        assertEquals(listOf(1, 2), ambiguousRows.map { it["callSeq"] })
        assertEquals(listOf("one", "two"), ambiguousRows.map { it["resultText"] })
        assertEquals(listOf("SUCCEEDED", "FAILED"), ambiguousRows.map { it["status"] })
        for (row in ambiguousRows) assertFalse(row.containsKey("approvalOutcome"))
        assertFalse(ambiguousRows.toString().contains("late-legacy"))

        val resolved = listOf(
            event(0, "turn/start", JSONObject().put("turn", 1)),
            toolCall(1, "same", name = "mcp__phone__task", arguments = "{\"run\":1}", phoneRunId = "run-1"),
            toolCall(2, "same", name = "mcp__phone__task", arguments = "{\"run\":2}", phoneRunId = "run-2"),
            toolResult(3, "same", JSONArray().put(textPart("one")), callSeq = 1),
            event(4, "approval/asked", JSONObject().put("id", "ask").put("callId", "same")),
            event(5, "approval/decided", JSONObject().put("id", "ask").put("outcome", "rejected")),
            toolResult(6, "same", JSONArray().put(textPart("two")), callSeq = 2),
        )
        val resolvedFollow = follow(resolved)
        val resolvedTools = toolItems(resolvedFollow)
        assertEquals(listOf("SUCCEEDED", "DENIED"), resolvedTools.map { it.status.name })
        assertEquals(listOf(null, ApprovalOutcome.REJECTED), resolvedTools.map { it.approvalOutcome })
        val resolvedRows = rows(resolvedFollow).items()
        assertEquals(listOf("phone-call:1:same", "phone-call:2:same"), resolvedRows.map { it["key"] })
        assertEquals(listOf("SUCCEEDED", "DENIED"), resolvedRows.map { it["status"] })
        assertFalse(resolvedRows[0].containsKey("approvalOutcome"))
        assertEquals("REJECTED", resolvedRows[1]["approvalOutcome"])
        assertEquals(listOf("one", "two"), resolvedRows.map { it["resultText"] })
    }
}

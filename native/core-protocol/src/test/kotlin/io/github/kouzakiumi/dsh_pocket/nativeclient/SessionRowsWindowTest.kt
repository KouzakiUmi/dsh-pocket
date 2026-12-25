package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Black-box regressions for [SessionRows.snapshot] over long mixed histories.
 *
 * Every assertion compares the returned window envelope and rows against the
 * corresponding suffix of the full [ChatTranscript.items] fold so windowed row
 * building stays indistinguishable from projecting the complete transcript.
 */
class SessionRowsWindowTest {
    private fun event(seq: Int, type: String, data: JSONObject): JSONObject = JSONObject()
        .put("type", "event")
        .put(
            "event",
            JSONObject().put("type", type).put("seq", seq).put("time", 10_000L + seq).put("data", data),
        )

    private fun textPart(text: String): JSONObject = JSONObject().put("type", "text").put("text", text)

    private fun user(
        seq: Int,
        text: String,
        rpcId: String? = null,
        imageId: String? = null,
        fileName: String? = null,
    ): JSONObject {
        val content = JSONArray().put(textPart(text))
        if (imageId != null) {
            content.put(
                JSONObject().put("type", "image").put(
                    "attachment",
                    JSONObject().put("attachmentId", imageId).put("mediaType", "image/png")
                        .put("bytes", 128L).put("width", 16).put("height", 16),
                ),
            )
        }
        if (fileName != null) {
            content.put(
                JSONObject().put("type", "file").put(
                    "attachment",
                    JSONObject().put("attachmentId", "f$seq").put("name", fileName).put("bytes", 64L),
                ),
            )
        }
        val source = JSONObject().put("kind", "user")
        if (rpcId != null) source.put("rpcId", rpcId)
        return event(
            seq,
            "user/message",
            JSONObject().put("id", "u$seq").put("role", "user").put("content", content).put("source", source),
        )
    }

    private fun assistant(
        seq: Int,
        text: String,
        turn: Int = 1,
        step: Int = seq,
        id: String = "m$seq",
        reasoning: String? = null,
        usage: JSONObject? = null,
        model: String? = null,
        saidAtUtc: Long? = null,
        toolCalls: List<JSONObject> = emptyList(),
    ): JSONObject {
        val content = JSONArray()
        if (text.isNotEmpty()) content.put(textPart(text))
        if (reasoning != null) content.put(JSONObject().put("type", "reasoning").put("text", reasoning))
        toolCalls.forEach(content::put)
        val source = JSONObject().put("kind", "model")
        if (model != null) source.put("model", model)
        val data = JSONObject().put("turn", turn).put("step", step).put(
            "message",
            JSONObject().put("id", id).put("role", "assistant").put("content", content).put("source", source),
        )
        if (usage != null) data.put("usage", usage)
        if (saidAtUtc != null) data.put("saidAtUtc", saidAtUtc)
        return event(seq, "assistant/message", data)
    }

    private fun toolCallPart(callId: String, name: String = "probe", arguments: String = "{}"): JSONObject =
        JSONObject().put("type", "tool-call").put("id", callId).put("name", name).put("arguments", arguments)

    private fun toolCall(
        seq: Int,
        callId: String,
        name: String = "probe",
        arguments: String = "{}",
        phoneRunId: String? = null,
        turn: Int = 1,
        step: Int = 1,
    ): JSONObject {
        val data = JSONObject().put("turn", turn).put("step", step)
            .put("callId", callId).put("name", name).put("arguments", arguments)
        if (phoneRunId != null) data.put("phoneRunId", phoneRunId)
        return event(seq, "tool/call", data)
    }

    private fun toolResult(
        seq: Int,
        callId: String,
        text: String,
        callSeq: Int? = null,
        isError: Boolean = false,
        error: JSONObject? = null,
        surfaceReplace: Boolean = false,
        turn: Int = 1,
        step: Int = 1,
    ): JSONObject {
        val data = JSONObject().put("turn", turn).put("step", step).put(
            "message",
            JSONObject().put("id", "res-$seq").put("role", "tool").put("toolCallId", callId)
                .put("isError", isError).put("content", JSONArray().put(textPart(text))),
        )
        if (error != null) data.put("error", error)
        val record = event(seq, "tool/result", data)
        val ev = record.getJSONObject("event")
        if (callSeq != null) ev.put("sourceEventSeqs", JSONArray().put(callSeq))
        if (surfaceReplace) ev.put("surfaceOp", JSONObject().put("op", "replace"))
        return record
    }

    private fun approvalAsked(seq: Int, approvalId: String, callId: String, toolName: String = "probe"): JSONObject =
        event(seq, "approval/asked", JSONObject().put("id", approvalId).put("toolName", toolName).put("callId", callId))

    private fun approvalDecided(seq: Int, approvalId: String, outcome: String): JSONObject =
        event(seq, "approval/decided", JSONObject().put("id", approvalId).put("outcome", outcome))

    private fun subagentSettled(seq: Int, summary: String, details: String? = null, sender: String? = null): JSONObject {
        val content = JSONArray().put(textPart(summary))
        if (details != null) content.put(textPart(details))
        val source = JSONObject().put("kind", "subagent-settled")
        if (sender != null) source.put("senderSessionId", sender)
        return event(
            seq,
            "user/message",
            JSONObject().put("id", "sub-$seq").put("role", "user").put("content", content).put("source", source),
        )
    }

    private fun autoResume(seq: Int): JSONObject = event(
        seq,
        "user/message",
        JSONObject().put("id", "ar-$seq").put("role", "user")
            .put("content", JSONArray().put(textPart("resume")))
            .put("source", JSONObject().put("kind", "session-auto-resume")),
    )

    private fun turnEnd(seq: Int, kind: String, turn: Int = 1, error: JSONObject? = null): JSONObject {
        val reason = JSONObject().put("kind", kind)
        if (error != null) reason.put("error", error)
        return event(seq, "turn/end", JSONObject().put("turn", turn).put("reason", reason))
    }

    private fun llmRetry(seq: Int, retry: Int, maxRetries: Int, failure: JSONObject? = null): JSONObject {
        val data = JSONObject().put("turn", 1).put("step", 1).put("retry", retry)
            .put("maxRetries", maxRetries).put("delayMs", 100)
        if (failure != null) data.put("failure", failure)
        return event(seq, "llm/retry", data)
    }

    private fun snapshotFrame(
        records: List<JSONObject>,
        cursor: Int = records.lastOrNull()?.getJSONObject("event")?.getInt("seq") ?: -1,
        hasMore: Boolean = false,
        revision: Int = 0,
    ): JSONObject = JSONObject()
        .put("type", "snapshot")
        .put("header", JSONObject().put("id", "s").put("createdAt", 0))
        .put("cursor", cursor)
        .put("records", JSONArray().also { array -> records.forEach(array::put) })
        .put("hasMore", hasMore)
        .put("assistantStream", JSONObject().put("revision", revision))

    private fun follow(records: List<JSONObject>, hasMore: Boolean = false): Pair<SessionFollow, SessionFollow.Epoch> {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        // Fixtures reserve sequence ranges for late tool results. Real snapshots
        // must be contiguous; fill those gaps with events that project no row.
        val baseline = ArrayList<JSONObject>()
        var next = records.first().getJSONObject("event").getInt("seq")
        for (record in records) {
            val seq = record.getJSONObject("event").getInt("seq")
            for (missing in next until seq) {
                baseline.add(event(missing, "session/title", JSONObject().put("title", "history")))
            }
            baseline.add(record)
            next = seq + 1
        }
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshotFrame(baseline, hasMore = hasMore)))
        return follow to epoch
    }

    private fun applyRecord(transcript: ChatTranscript, record: JSONObject) {
        assertTrue(transcript.apply(SessionLogEvent.fromJson(record.getJSONObject("event"))))
    }

    private fun prepend(transcript: ChatTranscript, records: List<JSONObject>, hasMore: Boolean) {
        val events = records.map { SessionLogEvent.fromJson(it.getJSONObject("event")) }
        transcript.prependHistory(HistoryPage(events, hasMore = hasMore))
    }

    private fun takeRows(follow: SessionFollow, generation: Int = 1): Map<String, Any> =
        checkNotNull(SessionRows.snapshot(generation, "s", follow.transcript, follow.revision ?: 0, follow.ready))

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any>.rowItems(): List<Map<String, Any?>> = get("items") as List<Map<String, Any?>>

    private fun expectedText(text: String): String =
        if (text.length <= SessionRows.MAX_FIELD_UTF16) text
        else text.substring(0, SessionRows.MAX_FIELD_UTF16 - SessionRows.TRUNCATION_MARKER.length) +
            SessionRows.TRUNCATION_MARKER

    private fun projectItem(item: ChatItem): Map<String, Any?> = linkedMapOf<String, Any?>().apply {
        when (item) {
            is UserChatItem -> {
                put("type", "user")
                put("key", item.key)
                put("seq", item.seq)
                put("time", item.time)
                put("text", expectedText(item.text))
                put("sourceKind", item.sourceKind)
                item.requestId?.let { put("requestId", it) }
                if (item.images.isNotEmpty()) {
                    put(
                        "images",
                        item.images.map { img ->
                            linkedMapOf<String, Any?>().apply {
                                put("attachmentId", img.attachmentId)
                                put("mediaType", img.mediaType)
                                img.bytes?.let { put("bytes", it) }
                                img.width?.let { put("width", it) }
                                img.height?.let { put("height", it) }
                                img.name?.let { put("name", it) }
                            }
                        },
                    )
                }
                if (item.files.isNotEmpty()) {
                    put(
                        "files",
                        item.files.map { file ->
                            linkedMapOf<String, Any?>().apply {
                                file.attachmentId?.let { put("attachmentId", it) }
                                file.name?.let { put("name", it) }
                                file.bytes?.let { put("bytes", it) }
                            }
                        },
                    )
                }
                if (item.text.length > SessionRows.MAX_FIELD_UTF16) put("textTruncated", true)
            }
            is AssistantChatItem -> {
                put("type", "assistant")
                put("key", item.key)
                put("id", item.id)
                put("seq", item.seq)
                if (item.time != null) put("time", item.time)
                if (item.turn != null) put("turn", item.turn)
                if (item.step != null) put("step", item.step)
                put("text", expectedText(item.text))
                put("reasoning", expectedText(item.reasoning))
                put("streaming", item.streaming)
                put("interrupted", item.interrupted)
                put("isFinalAnswer", item.isFinalAnswer)
                put("screenLine", item.screenLine)
                put("model", item.model)
                item.usage?.let { usage ->
                    put(
                        "usage",
                        linkedMapOf<String, Int>().apply {
                            put("inputTokens", usage.inputTokens)
                            put("outputTokens", usage.outputTokens)
                            usage.totalTokens?.let { put("totalTokens", it) }
                            usage.cacheReadTokens?.let { put("cacheReadTokens", it) }
                            usage.cacheWriteTokens?.let { put("cacheWriteTokens", it) }
                            usage.reasoningTokens?.let { put("reasoningTokens", it) }
                        },
                    )
                }
                if (item.text.length > SessionRows.MAX_FIELD_UTF16) put("textTruncated", true)
                if (item.reasoning.length > SessionRows.MAX_FIELD_UTF16) put("reasoningTruncated", true)
            }
            is ToolChatItem -> {
                put("type", "tool")
                put("key", item.key)
                put("callId", item.callId)
                put("name", item.name)
                put("arguments", expectedText(item.arguments))
                put("status", item.status.name)
                item.callSeq?.let { put("callSeq", it) }
                item.phoneRunId?.let { put("phoneRunId", it) }
                item.approvalOutcome?.let { put("approvalOutcome", it.name) }
                item.failure?.let { failure ->
                    put(
                        "failure",
                        linkedMapOf<String, Any?>().apply {
                            put("name", failure.name)
                            put("code", failure.code)
                            failure.reason?.let { reason ->
                                put("reason", expectedText(reason))
                                if (reason.length > SessionRows.MAX_FIELD_UTF16) put("reasonTruncated", true)
                            }
                        },
                    )
                }
                val resultText = item.resultText
                put("resultText", expectedText(resultText))
                put("seq", item.seq)
                if (item.arguments.length > SessionRows.MAX_FIELD_UTF16) put("argumentsTruncated", true)
                if (resultText.length > SessionRows.MAX_FIELD_UTF16) put("resultTruncated", true)
            }
            is NoticeChatItem -> {
                put("type", "notice")
                put("key", item.key)
                put("seq", item.seq)
                put("kind", item.kind)
                item.senderSessionId?.let { put("senderSessionId", it) }
                item.details?.let { details ->
                    put("details", expectedText(details))
                    if (details.length > SessionRows.MAX_FIELD_UTF16) put("detailsTruncated", true)
                }
                item.failure?.let { failure ->
                    put(
                        "failure",
                        linkedMapOf<String, Any?>().apply {
                            put("code", failure.code)
                            put("message", expectedText(failure.message))
                            if (failure.message.length > SessionRows.MAX_FIELD_UTF16) put("messageTruncated", true)
                            failure.status?.let { put("status", it) }
                        },
                    )
                }
                put("text", expectedText(item.text))
                if (item.text.length > SessionRows.MAX_FIELD_UTF16) put("textTruncated", true)
            }
        }
    }

    private fun assertMatchesFullItemsSuffix(transcript: ChatTranscript, snap: Map<String, Any>) {
        val full = transcript.items
        val expectedDurable = (full as? LiveChatItems)?.durableLength ?: full.size
        val windowStart = snap["windowStart"] as Int
        val totalLength = snap["totalLength"] as Int
        val rows = snap.rowItems()

        assertEquals(transcript.cursor, snap["cursor"])
        assertEquals(expectedDurable, snap["durableLength"])
        assertEquals(full.size, totalLength)
        assertTrue(windowStart in 0..totalLength)
        assertTrue(windowStart >= maxOf(0, totalLength - SessionRows.MAX_ROWS))
        assertEquals(windowStart > 0, snap["truncated"])
        assertEquals(totalLength - windowStart, rows.size)

        val expectedRows = full.subList(windowStart, totalLength).map(::projectItem)
        assertEquals(expectedRows, rows)
    }

    @Test
    fun longMixedHistoryMatchesFullItemsSuffixAtRowAndUtf16Boundaries() {
        val records = ArrayList<JSONObject>()
        var seq = 0
        // Shared turn/step outside the window steals m2.1 from the in-window duplicate.
        records.add(event(seq++, "turn/start", JSONObject().put("turn", 2)))
        records.add(assistant(seq++, "early shared key", turn = 2, step = 1, model = "model-a"))
        records.add(event(seq++, "session/title", JSONObject().put("title", "long-history")))

        // Mix every durable row kind past MAX_ROWS (140 * 4 + 1 = 561 durable rows).
        repeat(140) { group ->
            records.add(user(seq++, "u-$group", rpcId = if (group % 5 == 0) "rpc-$group" else null,
                imageId = if (group % 10 == 0) "img-$group" else null,
                fileName = if (group % 10 == 0) "f-$group.txt" else null))
            val asstSeq = seq++
            records.add(
                assistant(
                    asstSeq,
                    "a-$group",
                    turn = if (group == 135) 2 else group + 10,
                    step = 1,
                    id = if (group % 7 == 0) "screen:$group" else "msg-$group",
                    reasoning = if (group % 3 == 0) "r-$group" else null,
                    usage = if (group % 4 == 0) JSONObject().put("inputTokens", 10).put("outputTokens", 20) else null,
                    saidAtUtc = if (group % 7 == 0) 90_000L + group else null,
                ),
            )
            val callSeq = seq++
            records.add(toolCall(callSeq, "c-$group", arguments = "{\"g\":$group}"))
            records.add(
                toolResult(
                    seq++,
                    "c-$group",
                    "ok-$group",
                    callSeq = callSeq,
                    isError = group % 11 == 0,
                    error = if (group % 11 == 0) {
                        JSONObject().put("name", "ToolErr").put("code", "E$group").put("reason", "bad-$group")
                    } else null,
                ),
            )
            // Surface replacement must not create rows or mutate counts.
            if (group % 15 == 0) {
                records.add(toolResult(seq++, "c-$group", "ignored-replace", callSeq = callSeq, surfaceReplace = true))
            }
            when (group % 4) {
                0 -> records.add(subagentSettled(seq++, "settled-$group", details = "detail-$group", sender = "child-$group"))
                1 -> records.add(autoResume(seq++))
                2 -> records.add(
                    llmRetry(
                        seq++,
                        retry = 1,
                        maxRetries = 3,
                        failure = JSONObject().put("code", "RATE").put("status", 429).put("message", "slow"),
                    ),
                )
                else -> records.add(turnEnd(seq++, "aborted", turn = group + 10))
            }
            // Ignored control events.
            records.add(event(seq++, "model/selection", JSONObject().put("model", "m-$group")))
        }

        val (follow, _) = follow(records)
        val transcript = follow.transcript
        // Append a live streaming draft tail (2 rows: assistant + tool call).
        assertTrue(transcript.apply(AssistantStreamStarted("live-1", 1, turn = 500, step = 1, startedAfterSeq = seq - 1)))
        assertTrue(transcript.apply(AssistantChunkEvent("live-1", 2, 0, 1L, TextDeltaChunk(0, "draft-text"))))
        assertTrue(
            transcript.apply(
                AssistantChunkEvent("live-1", 3, 1, 2L, ToolCallDeltaChunk(1, "draft-call", "write", "{\"x\":1}")),
            ),
        )

        val rowBounded = takeRows(follow)
        assertEquals(SessionRows.MAX_ROWS, rowBounded.rowItems().size)
        assertEquals(true, rowBounded["truncated"])
        assertEquals((rowBounded["totalLength"] as Int) - 2, rowBounded["durableLength"])
        assertMatchesFullItemsSuffix(transcript, rowBounded)

        // Check duplicate turn=2/step=1 row inside window fell back to its id key.
        val dupAssistant = rowBounded.rowItems().first { it["type"] == "assistant" && it["text"] == "a-135" }
        assertEquals(2, dupAssistant["turn"])
        assertEquals(1, dupAssistant["step"])
        assertTrue((dupAssistant["key"] as String).startsWith("a"))
        assertFalse(rowBounded.rowItems().any { it["key"] == "m2.1" })

        // Push the window past MAX_UTF16 with large mixed rows so it drops well below MAX_ROWS.
        repeat(5) { idx ->
            applyRecord(transcript, assistant(seq++, "L".repeat(55_000), turn = 600 + idx, step = 1))
        }
        val utf16Bounded = takeRows(follow)
        val windowStart = utf16Bounded["windowStart"] as Int
        val totalLength = utf16Bounded["totalLength"] as Int
        assertEquals(true, utf16Bounded["truncated"])
        assertTrue(windowStart > totalLength - SessionRows.MAX_ROWS)
        assertTrue(utf16Bounded.rowItems().size < SessionRows.MAX_ROWS)
        assertMatchesFullItemsSuffix(transcript, utf16Bounded)
    }

    @Test
    fun outOfWindowDispatchedToolWithSameCallIdStaysDistinctAndLateEventsTargetRightOwner() {
        val records = ArrayList<JSONObject>()
        // Out-of-window calls whose IDs will be reused inside the window.
        records.add(event(0, "turn/start", JSONObject().put("turn", 1)))
        records.add(assistant(1, "", turn = 1, step = 1, toolCalls = listOf(toolCallPart("shared", "probe", "{\"epoch\":\"old\"}"))))
        records.add(toolCall(2, "shared", name = "probe", arguments = "{\"epoch\":\"old\"}"))
        records.add(toolCall(3, "shared-phone", name = "mcp__phone__task", arguments = "{\"run\":\"old\"}", phoneRunId = "run-old"))
        records.add(approvalAsked(4, "ask-old", "shared-phone", toolName = "mcp__phone__task"))
        records.add(toolCall(5, "shared-done", name = "probe", arguments = "{\"d\":\"old\"}"))
        records.add(toolResult(6, "shared-done", "done-old", callSeq = 5))

        // Push the initial three tool rows well outside the 500-row window.
        for (seq in 10..519) records.add(user(seq, "pad-$seq"))

        // In-window invocations reusing all three provider callIds.
        records.add(toolCall(1002, "shared", name = "probe", arguments = "{\"epoch\":\"new\"}"))
        records.add(toolCall(1004, "shared-phone", name = "mcp__phone__task", arguments = "{\"run\":\"new\"}", phoneRunId = "run-new"))
        records.add(toolCall(1006, "shared-done", name = "probe", arguments = "{\"d\":\"new\"}"))

        // Late results and approval decision targeting out-of-window vs in-window calls.
        records.add(toolResult(1010, "shared", "for-old", callSeq = 2))
        records.add(toolResult(1011, "shared", "for-new", callSeq = 1002))
        records.add(toolResult(1012, "shared-done", "legacy-for-new"))
        records.add(toolResult(1013, "shared-phone", "legacy-must-ignore"))
        records.add(approvalDecided(1014, "ask-old", "rejected"))
        records.add(toolResult(1015, "shared-phone", "old-phone-result", callSeq = 3))
        records.add(
            toolResult(
                1016,
                "shared-phone",
                "new-phone-err",
                callSeq = 1004,
                isError = true,
                error = JSONObject().put("name", "PhoneErr").put("code", "TIMEOUT").put("reason", "timed out"),
            ),
        )

        val (follow, _) = follow(records)
        val snap = takeRows(follow)
        val full = follow.transcript.items
        assertEquals(516, snap["totalLength"])
        assertEquals(516, snap["durableLength"])
        assertEquals(16, snap["windowStart"])
        assertEquals(true, snap["truncated"])
        assertMatchesFullItemsSuffix(follow.transcript, snap)

        // Confirm out-of-window owners received their own late results and approval outcome.
        val oldShared = full[0] as ToolChatItem
        assertEquals("tool-call:2:shared", oldShared.key)
        assertEquals("for-old", oldShared.resultText)
        assertEquals(ToolStatus.SUCCEEDED, oldShared.status)

        val oldPhone = full[1] as ToolChatItem
        assertEquals("phone-call:3:shared-phone", oldPhone.key)
        assertEquals("run-old", oldPhone.phoneRunId)
        assertEquals(ApprovalOutcome.REJECTED, oldPhone.approvalOutcome)
        assertEquals(ToolStatus.DENIED, oldPhone.status)
        assertEquals("old-phone-result", oldPhone.resultText)

        // Confirm in-window tail rows stay isolated from the out-of-window events.
        val tail = snap.rowItems().takeLast(3)
        assertEquals(listOf("tool-call:1002:shared", "phone-call:1004:shared-phone", "tool-call:1006:shared-done"), tail.map { it["key"] })
        assertEquals(listOf("SUCCEEDED", "FAILED", "SUCCEEDED"), tail.map { it["status"] })
        assertEquals(listOf("for-new", "new-phone-err", "legacy-for-new"), tail.map { it["resultText"] })
        assertEquals(listOf(1002, 1004, 1006), tail.map { it["callSeq"] })
        assertEquals("run-new", tail[1]["phoneRunId"])
        assertFalse(tail[1].containsKey("approvalOutcome"))
        assertEquals(mapOf("name" to "PhoneErr", "code" to "TIMEOUT", "reason" to "timed out"), tail[1]["failure"])
        assertFalse(snap.rowItems().toString().contains("legacy-must-ignore"))
    }

    @Test
    fun outOfWindowDeclaredToolIsReusedByInWindowDispatchAndLegacyResult() {
        val records = ArrayList<JSONObject>()
        // Declared (not yet dispatched) outside the window.
        records.add(assistant(1, "", turn = 1, step = 1, toolCalls = listOf(toolCallPart("adv-dispatch", "read", "{\"p\":\"old\"}"))))
        records.add(assistant(2, "", turn = 1, step = 2, toolCalls = listOf(toolCallPart("adv-legacy", "glob", "{\"g\":\"*\"}"))))
        for (seq in 10..519) records.add(user(seq, "pad-$seq"))

        val (follow, _) = follow(records)
        val transcript = follow.transcript

        // Dispatch for adv-dispatch reuses the out-of-window placeholder instead of creating an in-window row.
        applyRecord(transcript, toolCall(600, "adv-dispatch", name = "read", arguments = "{\"p\":\"new\"}"))
        val afterDispatch = takeRows(follow)
        assertEquals(512, afterDispatch["totalLength"])
        assertEquals(12, afterDispatch["windowStart"])
        assertFalse(afterDispatch.rowItems().any { it["callId"] == "adv-dispatch" })
        assertMatchesFullItemsSuffix(transcript, afterDispatch)

        // Unmatched non-null callSeq is ignored; legacy result (no callSeq) settles the out-of-window placeholder.
        applyRecord(transcript, toolResult(601, "adv-legacy", "unmatched-callseq", callSeq = 999))
        applyRecord(transcript, toolResult(602, "adv-legacy", "legacy-hit"))
        val afterLegacy = takeRows(follow)
        assertEquals(512, afterLegacy["totalLength"])
        assertEquals(12, afterLegacy["windowStart"])
        assertFalse(afterLegacy.rowItems().any { it["callId"] == "adv-legacy" })
        assertFalse(afterLegacy.rowItems().toString().contains("unmatched-callseq"))
        assertMatchesFullItemsSuffix(transcript, afterLegacy)

        // Subsequent declarations/dispatches with the same IDs now create new rows inside the window.
        applyRecord(transcript, assistant(603, "", turn = 1, step = 3, toolCalls = listOf(toolCallPart("adv-dispatch", "read", "{\"p\":\"second\"}"))))
        applyRecord(transcript, toolCall(604, "adv-legacy", name = "glob", arguments = "{\"g\":\"*.kt\"}"))
        // Late result for the first out-of-window dispatch must not settle the new in-window row.
        applyRecord(transcript, toolResult(605, "adv-dispatch", "first-result", callSeq = 600))

        val finalSnap = takeRows(follow)
        assertEquals(514, finalSnap["totalLength"])
        assertEquals(514, finalSnap["durableLength"])
        assertEquals(14, finalSnap["windowStart"])
        assertEquals(true, finalSnap["truncated"])
        assertMatchesFullItemsSuffix(transcript, finalSnap)

        val oldDispatch = transcript.items[0] as ToolChatItem
        assertEquals("tool-call:600:adv-dispatch", oldDispatch.key)
        assertEquals(1, oldDispatch.seq)
        assertEquals(600, oldDispatch.callSeq)
        assertEquals("first-result", oldDispatch.resultText)
        assertEquals(ToolStatus.SUCCEEDED, oldDispatch.status)

        val oldLegacy = transcript.items[1] as ToolChatItem
        assertEquals("tadv-legacy", oldLegacy.key)
        assertEquals(2, oldLegacy.seq)
        assertNull(oldLegacy.callSeq)
        assertEquals("legacy-hit", oldLegacy.resultText)
        assertEquals(ToolStatus.SUCCEEDED, oldLegacy.status)

        val newRows = finalSnap.rowItems().takeLast(2)
        assertEquals(listOf("tadv-dispatch", "tool-call:604:adv-legacy"), newRows.map { it["key"] })
        assertEquals(listOf("RUNNING", "RUNNING"), newRows.map { it["status"] })
        assertEquals(listOf("", ""), newRows.map { it["resultText"] })
        assertFalse(newRows[0].containsKey("callSeq"))
        assertEquals(604, newRows[1]["callSeq"])
    }

    @Test
    fun crossWindowSplitApprovalDisambiguatesOnlyAfterOutOfWindowResult() {
        val records = ArrayList<JSONObject>()
        // split-ok is resolved outside the window; ambig remains unresolved outside the window.
        records.add(toolCall(1, "split-ok", name = "probe"))
        records.add(toolResult(2, "split-ok", "ok", callSeq = 1))
        records.add(toolCall(3, "ambig", name = "probe"))
        for (seq in 10..519) records.add(user(seq, "pad-$seq"))
        records.add(toolCall(600, "split-ok", name = "probe"))
        records.add(approvalAsked(601, "ask-split-ok", "split-ok"))
        records.add(toolCall(602, "ambig", name = "probe"))

        val (follow, _) = follow(records)
        val transcript = follow.transcript
        assertTrue(transcript.apply(ApprovalRequestedEvent(ApprovalRequest("host-ambig", "s", "probe", callId = "ambig"))))

        // split-ok is unambiguous because the old call already settled; ambig stays ambiguous.
        val ambiguousSnap = takeRows(follow)
        assertMatchesFullItemsSuffix(transcript, ambiguousSnap)
        val beforeTail = ambiguousSnap.rowItems().takeLast(2)
        assertEquals(listOf("AWAITING_APPROVAL", "RUNNING"), beforeTail.map { it["status"] })

        // Settling the out-of-window ambig call must flip the in-window ambig row to AWAITING_APPROVAL.
        applyRecord(transcript, toolResult(603, "ambig", "old-done", callSeq = 3))
        val disambiguatedSnap = takeRows(follow)
        assertMatchesFullItemsSuffix(transcript, disambiguatedSnap)
        assertEquals("AWAITING_APPROVAL", disambiguatedSnap.rowItems().last()["status"])

        // Cancelling the host request flips it back to RUNNING.
        assertTrue(transcript.apply(HostRequestCancelledEvent("host-ambig")))
        val cancelledSnap = takeRows(follow)
        assertMatchesFullItemsSuffix(transcript, cancelledSnap)
        assertEquals("RUNNING", cancelledSnap.rowItems().last()["status"])

        // allowed-once approval followed by result succeeds without being marked DENIED.
        applyRecord(transcript, approvalDecided(604, "ask-split-ok", "allowed-once"))
        applyRecord(transcript, toolResult(605, "split-ok", "ran", callSeq = 600))
        val settledSnap = takeRows(follow)
        assertMatchesFullItemsSuffix(transcript, settledSnap)
        val splitRow = settledSnap.rowItems().first { it["key"] == "tool-call:600:split-ok" }
        assertEquals("SUCCEEDED", splitRow["status"])
        assertEquals("ALLOWED_ONCE", splitRow["approvalOutcome"])
        assertEquals("ran", splitRow["resultText"])
    }

    @Test
    fun outOfWindowTurnEndKeepsLateResultIsolatedFromInWindowSameCallId() {
        val records = ArrayList<JSONObject>()
        records.add(toolCall(1, "reused", name = "probe"))
        records.add(turnEnd(2, "aborted", turn = 1))
        for (seq in 10..519) records.add(user(seq, "pad-$seq"))
        records.add(event(600, "turn/start", JSONObject().put("turn", 2)))
        records.add(toolCall(601, "reused", name = "probe", turn = 2))
        records.add(approvalAsked(602, "ask-new", "reused"))

        val (follow, _) = follow(records)
        val transcript = follow.transcript
        val beforeLate = takeRows(follow)
        assertMatchesFullItemsSuffix(transcript, beforeLate)
        assertEquals("AWAITING_APPROVAL", beforeLate.rowItems().last()["status"])

        // Late result targets the out-of-window cancelled call, leaving the in-window call untouched.
        applyRecord(transcript, toolResult(603, "reused", "late-for-cancelled", callSeq = 1))
        val afterOldResult = takeRows(follow)
        assertMatchesFullItemsSuffix(transcript, afterOldResult)
        val oldCancelled = transcript.items[0] as ToolChatItem
        assertEquals(ToolStatus.SUCCEEDED, oldCancelled.status)
        assertEquals("late-for-cancelled", oldCancelled.resultText)
        assertEquals("AWAITING_APPROVAL", afterOldResult.rowItems().last()["status"])
        assertEquals("", afterOldResult.rowItems().last()["resultText"])

        // Denying and settling the in-window call marks only the in-window row DENIED.
        applyRecord(transcript, approvalDecided(604, "ask-new", "rejected"))
        applyRecord(transcript, toolResult(605, "reused", "denied", callSeq = 601, isError = true))
        val afterDeny = takeRows(follow)
        assertMatchesFullItemsSuffix(transcript, afterDeny)
        val deniedRow = afterDeny.rowItems().last()
        assertEquals("tool-call:601:reused", deniedRow["key"])
        assertEquals("DENIED", deniedRow["status"])
        assertEquals("REJECTED", deniedRow["approvalOutcome"])
        assertEquals("denied", deniedRow["resultText"])
    }

    @Test
    fun prependHistoryShiftsAbsoluteOffsetsWithKeyMigrationAndOrphanBackfill() {
        val tailRecords = ArrayList<JSONObject>()
        tailRecords.add(assistant(800, "tail-9-1", turn = 9, step = 1))
        tailRecords.add(toolResult(801, "backfill", "orphan-until-page2", callSeq = 10))
        tailRecords.add(toolCall(802, "page-dup", name = "probe", arguments = "{\"v\":\"tail\"}"))
        for (seq in 803..1199) tailRecords.add(user(seq, "tail-$seq"))

        val (follow, _) = follow(tailRecords, hasMore = true)
        val transcript = follow.transcript
        assertTrue(transcript.apply(AssistantStreamStarted("draft-1", 1, turn = 9, step = 2, startedAfterSeq = 1199)))
        assertTrue(transcript.apply(AssistantChunkEvent("draft-1", 2, 0, 1L, TextDeltaChunk(0, "draft-text"))))
        assertTrue(transcript.apply(AssistantChunkEvent("draft-1", 3, 1, 2L, ToolCallDeltaChunk(1, "page-dup", "probe", "{}"))))

        val initial = takeRows(follow)
        assertEquals(1199, initial["cursor"])
        assertEquals(400, initial["durableLength"])
        assertEquals(402, initial["totalLength"])
        assertEquals(0, initial["windowStart"])
        assertEquals(false, initial["truncated"])
        assertMatchesFullItemsSuffix(transcript, initial)

        // Page 1 introduces an earlier turn=9/step=1 message and an earlier page-dup call.
        val page1 = ArrayList<JSONObject>()
        page1.add(assistant(500, "older-9-1", turn = 9, step = 1))
        page1.add(toolCall(501, "page-dup", name = "probe", arguments = "{\"v\":\"page1\"}"))
        for (seq in 502..649) page1.add(user(seq, "p1-$seq"))
        prepend(transcript, page1, hasMore = true)

        val afterPage1 = takeRows(follow)
        assertEquals(1199, afterPage1["cursor"])
        assertEquals(550, afterPage1["durableLength"])
        assertEquals(552, afterPage1["totalLength"])
        assertEquals(52, afterPage1["windowStart"])
        assertEquals(true, afterPage1["truncated"])
        assertEquals(SessionRows.MAX_ROWS, afterPage1.rowItems().size)
        assertMatchesFullItemsSuffix(transcript, afterPage1)

        // m9.1 moved to the prepended out-of-window message; seq=800 keeps turn/step with fallback id key.
        assertEquals("m9.1", transcript.items[0].key)
        val shiftedAssistant = afterPage1.rowItems()[98]
        assertEquals("a800", shiftedAssistant["key"])
        assertEquals("a800", shiftedAssistant["id"])
        assertEquals(9, shiftedAssistant["turn"])
        assertEquals(1, shiftedAssistant["step"])

        // Page 2 supplies the missing callSeq=10 dispatch, removing the in-window orphan row.
        val page2 = ArrayList<JSONObject>()
        page2.add(toolCall(10, "backfill", name = "read", arguments = "{\"p\":\"backfilled\"}"))
        for (seq in 11..109) page2.add(user(seq, "p2-$seq"))
        prepend(transcript, page2, hasMore = false)

        val afterPage2 = takeRows(follow)
        assertEquals(1199, afterPage2["cursor"])
        assertEquals(649, afterPage2["durableLength"])
        assertEquals(651, afterPage2["totalLength"])
        assertEquals(151, afterPage2["windowStart"])
        assertEquals(true, afterPage2["truncated"])
        assertEquals(SessionRows.MAX_ROWS, afterPage2.rowItems().size)
        assertMatchesFullItemsSuffix(transcript, afterPage2)

        assertFalse(afterPage2.rowItems().any { it["callId"] == "backfill" })
        val backfilled = transcript.items[0] as ToolChatItem
        assertEquals("tool-call:10:backfill", backfilled.key)
        assertEquals(10, backfilled.callSeq)
        assertEquals("orphan-until-page2", backfilled.resultText)
        assertEquals(ToolStatus.SUCCEEDED, backfilled.status)

        val rowsAfterPage2 = afterPage2.rowItems()
        assertEquals("a800", rowsAfterPage2[99]["key"])
        assertEquals("tool-call:802:page-dup", rowsAfterPage2[100]["key"])
        assertEquals("{\"v\":\"tail\"}", rowsAfterPage2[100]["arguments"])
        assertEquals("m9.2", rowsAfterPage2[498]["key"])
        assertEquals("tpage-dup", rowsAfterPage2[499]["key"])
    }

    @Test
    fun prependHistoryShiftsUtf16WindowStartWithoutChangingVisibleSuffix() {
        val tail = (0 until 5).map { idx -> user(300 + idx, "${'a' + idx}".repeat(55_000)) }
        val (follow, _) = follow(tail, hasMore = true)
        val before = takeRows(follow)
        assertEquals(304, before["cursor"])
        assertEquals(5, before["durableLength"])
        assertEquals(5, before["totalLength"])
        assertEquals(1, before["windowStart"])
        assertEquals(true, before["truncated"])
        assertMatchesFullItemsSuffix(follow.transcript, before)

        val older = (0 until 250).map { seq -> user(seq, "old-$seq") }
        prepend(follow.transcript, older, hasMore = false)
        val after = takeRows(follow)
        assertEquals(304, after["cursor"])
        assertEquals(255, after["durableLength"])
        assertEquals(255, after["totalLength"])
        assertEquals(251, after["windowStart"])
        assertEquals(true, after["truncated"])
        assertEquals(before.rowItems(), after.rowItems())
        assertMatchesFullItemsSuffix(follow.transcript, after)
    }

    @Test
    fun inWindowLargeToolResultShrinksUtf16WindowAndKeepsOffsetsConsistent() {
        val records = ArrayList<JSONObject>()
        // Medium-sized user rows keep the initial window trimmed by UTF-16 budget before expansion.
        for (seq in 0..504) records.add(user(seq, "u$seq-" + "p".repeat(200)))
        records.add(toolCall(505, "expand", name = "probe", arguments = "{\"big\":true}"))
        for (idx in 0 until 3) records.add(assistant(506 + idx, "a".repeat(50_000), turn = 2 + idx, step = 1))

        val (follow, _) = follow(records)
        val transcript = follow.transcript
        val before = takeRows(follow)
        val beforeStart = before["windowStart"] as Int
        assertEquals(509, before["totalLength"])
        assertEquals(509, before["durableLength"])
        assertEquals(true, before["truncated"])
        assertTrue(beforeStart in 1 until 505)
        assertNotNull(before.rowItems().firstOrNull { it["key"] == "tool-call:505:expand" })
        assertMatchesFullItemsSuffix(transcript, before)

        // Ignored event and surface replacement leave windowStart and rows intact while cursor advances.
        applyRecord(transcript, event(510, "model/selection", JSONObject().put("model", "next")))
        applyRecord(transcript, toolResult(511, "expand", "replaced", callSeq = 505, surfaceReplace = true))
        val unchanged = takeRows(follow)
        assertEquals(511, unchanged["cursor"])
        assertEquals(beforeStart, unchanged["windowStart"])
        assertEquals(before.rowItems(), unchanged.rowItems())
        assertMatchesFullItemsSuffix(transcript, unchanged)

        // Oversized result keeps totalLength at 509 but pushes windowStart forward sharply.
        applyRecord(transcript, toolResult(512, "expand", "r".repeat(SessionRows.MAX_FIELD_UTF16 + 200), callSeq = 505))
        val after = takeRows(follow)
        val afterStart = after["windowStart"] as Int
        assertEquals(512, after["cursor"])
        assertEquals(509, after["totalLength"])
        assertEquals(509, after["durableLength"])
        assertEquals(true, after["truncated"])
        assertTrue(afterStart > beforeStart)
        assertTrue(afterStart <= 505)
        assertMatchesFullItemsSuffix(transcript, after)

        val expanded = after.rowItems().first { it["key"] == "tool-call:505:expand" }
        assertEquals("SUCCEEDED", expanded["status"])
        assertEquals(true, expanded["resultTruncated"])
        assertEquals(SessionRows.MAX_FIELD_UTF16, (expanded["resultText"] as String).length)
        assertTrue((expanded["resultText"] as String).endsWith(SessionRows.TRUNCATION_MARKER))
    }
}

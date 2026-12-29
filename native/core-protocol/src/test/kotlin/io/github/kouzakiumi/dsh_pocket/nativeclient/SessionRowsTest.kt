package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Bounded native row projection over the same SessionFollow/ChatTranscript fold. */
class SessionRowsTest {
    @Test fun onlyTheFinalDurableReplyOfAnEligibleTurnCanBranch() {
        fun log(vararg rows: SessionLogEvent) = rows.fold<SessionLogEvent, SessionArtifactLog?>(null) { tail, row ->
            SessionArtifactLog(tail, row)
        }!!.replyPoints()
        val begin = TurnStartedEvent(1, 1, JSONObject(), 1)
        val message = Message("id", MessageRole.ASSISTANT, listOf(TextPart("answer")), MessageSource("model", JSONObject()))
        fun reply(seq: Int) = AssistantMessageEvent(seq, 2, JSONObject(), 1, 1, message, null, false)
        fun finish(reason: String) = TurnEndedEvent(4, 4, JSONObject(), 1, TurnEndReason(reason))
        val finished = log(begin, reply(2), reply(3), finish("completed"))
        assertEquals(setOf(2, 3), finished.finished)
        assertEquals(setOf(3), finished.branchable)
        assertEquals(setOf(3), finished.regenerable)
        val failed = log(begin, reply(2), reply(3), finish("error"))
        assertEquals(setOf(3), failed.branchable)
        assertTrue(failed.regenerable.isEmpty())
        val crashed = log(begin, reply(2), reply(3), finish("interrupted"))
        assertTrue(crashed.branchable.isEmpty())
        assertTrue(crashed.regenerable.isEmpty())
        val stopped = AssistantMessageEvent(3, 3, JSONObject(), 1, 1, message, null, true)
        val aborted = log(begin, reply(2), stopped, finish("aborted"))
        assertEquals(setOf(3), aborted.branchable)
        assertTrue(aborted.regenerable.isEmpty())
        val blank = AssistantMessageEvent(3, 3, JSONObject(), 1, 2,
            Message("blank", MessageRole.ASSISTANT, listOf(TextPart("  ")), message.source), null, false)
        val tool = ToolCallEvent(3, 3, JSONObject(), 1, 2, "call", "read", "{}")
        for (tail in listOf(blank, tool)) {
            val points = log(begin, reply(2), tail, finish("completed"))
            assertEquals(setOf(2), points.branchable)
            assertTrue(points.regenerable.isEmpty())
        }
        assertTrue(log(begin, blank, finish("completed")).branchable.isEmpty())
        assertTrue(log(begin, reply(2), finish("completed")).branchable.isEmpty())
        assertTrue(log(begin, reply(2)).finished.isEmpty())
        assertTrue(log(reply(3), finish("completed")).finished.isEmpty())
    }

    private fun event(seq: Int, type: String, data: JSONObject): JSONObject = JSONObject()
        .put("type", "event")
        .put(
            "event",
            JSONObject().put("type", type).put("seq", seq).put("time", 1_000L + seq).put("data", data),
        )

    private fun user(seq: Int, text: String): JSONObject = event(
        seq,
        "user/message",
        JSONObject()
            .put("id", "u$seq")
            .put("role", "user")
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
            .put("source", JSONObject().put("kind", "user")),
    )

    private fun assistantMessageData(
        seq: Int,
        text: String,
        id: String = "m$seq",
        usage: JSONObject? = null,
        saidAtUtc: Long? = null,
    ): JSONObject = JSONObject().put("turn", 1).put("step", seq).put(
        "message",
        JSONObject().put("id", id).put("role", "assistant")
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
            .put("source", JSONObject().put("kind", "model")),
    ).apply {
        if (usage != null) put("usage", usage)
        if (saidAtUtc != null) put("saidAtUtc", saidAtUtc)
    }

    private fun assistant(seq: Int, text: String): JSONObject =
        event(seq, "assistant/message", assistantMessageData(seq, text))

    private fun snapshot(vararg records: JSONObject, revision: Int = 0): JSONObject = JSONObject()
        .put("type", "snapshot")
        .put("header", JSONObject().put("id", "s").put("createdAt", 0))
        .put("cursor", records.size - 1)
        .put("records", JSONArray().also { array -> records.forEach(array::put) })
        .put("hasMore", false)
        .put("assistantStream", JSONObject().put("revision", revision))

    private fun stream(frame: JSONObject): JSONObject = JSONObject()
        .put("type", "assistant-stream")
        .put("frame", frame)

    private fun chunk(revision: Int, index: Int, chunk: JSONObject, attemptId: String = "draft"): JSONObject = stream(
        JSONObject()
            .put("type", "chunk")
            .put("attemptId", attemptId)
            .put("revision", revision)
            .put("index", index)
            .put("chunk", chunk),
    )

    private fun follow(records: List<JSONObject>): SessionFollow {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(*records.toTypedArray())))
        return follow
    }

    private fun rows(follow: SessionFollow): Map<String, Any> =
        checkNotNull(SessionRows.snapshot(7, "s", follow.transcript, follow.revision ?: 0, follow.ready))

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any>.items(): List<Map<String, Any?>> = get("items") as List<Map<String, Any?>>

    private fun utf16(value: Any?): Int = when (value) {
        is String -> value.length
        is Map<*, *> -> value.entries.sumOf { utf16(it.key) + utf16(it.value) }
        is List<*> -> value.sumOf { utf16(it) }
        else -> 0
    }

    private fun JSONObject.attach(type: String, metadata: JSONObject) = apply {
        getJSONObject("event").getJSONObject("data").getJSONArray("content")
            .put(JSONObject().put("type", type).put("attachment", metadata))
    }

    @Test fun durableUserAttachmentsExposeOnlyImmutableDisplayMetadata() {
        val image = JSONObject().put("attachmentId", "a").put("mediaType", "image/png")
            .put("bytes", 42).put("width", 3).put("height", 4).put("name", "photo.png")
            .put("originalDimensions", JSONObject().put("width", 6).put("height", 8).put("unknown", 13))
            .put("coordinateSpace", JSONObject().put("width", 30).put("height", 40))
            .put("data", "private").put("path", "/private/image").put("raw", JSONObject())
        val file = JSONObject().put("attachmentId", "b").put("bytes", 7).put("name", "doc.txt")
            .put("mediaType", "text/plain").put("path", "/private/file").put("url", "private")
        val attached = user(0, "")
            .attach("image", image)
            .attach("file", file)
            .attach("image", JSONObject().put("attachmentId", "c").put("mediaType", "image/jpeg"))
            .attach("file", JSONObject().put("name", "legacy.txt"))
            .attach("file", JSONObject().put("path", "/private"))
        val items = rows(follow(listOf(attached, user(1, "plain")))).items()
        assertEquals(listOf(
            mapOf("attachmentId" to "a", "mediaType" to "image/png", "bytes" to 42L,
                "width" to 3, "height" to 4, "name" to "photo.png",
                "originalDimensions" to mapOf("width" to 6, "height" to 8),
                "coordinateSpace" to mapOf("width" to 30, "height" to 40)),
            mapOf("attachmentId" to "c", "mediaType" to "image/jpeg"),
        ), items[0]["images"])
        assertEquals(listOf(
            mapOf("attachmentId" to "b", "name" to "doc.txt", "bytes" to 7L),
            mapOf("name" to "legacy.txt"),
            emptyMap<String, Any>(),
        ), items[0]["files"])
        assertFalse(items[0].containsKey("attachmentsTruncated"))
        for (key in listOf("images", "files")) {
            assertFalse(items[1].containsKey(key))
            val attachments = items[0][key] as MutableList<*>
            assertThrows(UnsupportedOperationException::class.java) { attachments.clear() }
            assertThrows(UnsupportedOperationException::class.java) { (attachments.first() as MutableMap<*, *>).clear() }
        }
    }

    @Test fun imageAndFileBytesRemainLongAcrossIntAndLongBoundaries() {
        val sizes = listOf(0L, 1L, Int.MAX_VALUE.toLong(), Int.MAX_VALUE.toLong() + 1, 1L shl 32, Long.MAX_VALUE)
        val images = sizes.mapIndexed { index, bytes ->
            JSONObject().put("attachmentId", "i$index").put("mediaType", "image/png").put("bytes", bytes)
        }
        val files = sizes.mapIndexed { index, bytes ->
            JSONObject().put("attachmentId", "f$index").put("name", "$index.bin").put("bytes", bytes)
        }
        val attached = user(0, "caption")
        images.forEach { attached.attach("image", it) }
        files.forEach { attached.attach("file", it) }
        val items = rows(follow(listOf(attached, user(1, "plain")))).items()
        assertEquals(sizes, (items[0]["images"] as List<*>).map { (it as Map<*, *>)["bytes"] })
        assertEquals(sizes, (items[0]["files"] as List<*>).map { (it as Map<*, *>)["bytes"] })
        assertFalse(items[0].containsKey("attachmentsTruncated"))
        assertFalse(items[1].containsKey("images"))
    }

    @Test fun attachmentByteCountsNeverRoundThroughDoubleOrClampOnOverflow() {
        fun size(literal: String) = FileAttachment.fromJson(JSONObject("""{"bytes":$literal}""")).bytes
        assertEquals(9_007_199_254_740_993L, size("9007199254740993"))
        assertEquals(9_007_199_254_740_993L, size("9007199254740993.0"))
        assertNull(size("9007199254740993.5"))
        assertNull(size("9223372036854775808"))
        assertNull(size("-9223372036854775809"))
        // Android org.json may deliver a double for an out-of-range literal.
        assertNull(FileAttachment.fromJson(JSONObject().put("bytes", Long.MAX_VALUE.toDouble())).bytes)
    }

    @Test fun missingAndExplicitNullAttachmentBytesStayAbsentFromRows() {
        val attached = user(0, "caption")
            .attach("image", JSONObject().put("attachmentId", "missing").put("mediaType", "image/png"))
            .attach("image", JSONObject().put("attachmentId", "null").put("mediaType", "image/png")
                .put("bytes", JSONObject.NULL))
            .attach("file", JSONObject().put("attachmentId", "missing").put("name", "missing.bin"))
            .attach("file", JSONObject().put("attachmentId", "null").put("name", "null.bin")
                .put("bytes", JSONObject.NULL))
        val item = rows(follow(listOf(attached))).items().single()
        assertEquals(listOf("missing", "null"), (item["images"] as List<*>).map { (it as Map<*, *>)["attachmentId"] })
        assertEquals(listOf("missing", "null"), (item["files"] as List<*>).map { (it as Map<*, *>)["attachmentId"] })
        assertTrue((item["images"] as List<*>).all { (it as Map<*, *>).containsKey("bytes").not() })
        assertTrue((item["files"] as List<*>).all { (it as Map<*, *>).containsKey("bytes").not() })
        assertFalse(item.containsKey("attachmentsTruncated"))
    }

    @Test fun attachmentKeysAndStringValuesCountTowardTheExactWindowLimit() {
        fun window(length: Int) = rows(follow((0..2).map { user(it, "x".repeat(SessionRows.MAX_FIELD_UTF16)) } +
            user(3, "x".repeat(length))
                .attach("image", JSONObject().put("attachmentId", "a").put("mediaType", "image/png")
                    .put("name", "🌙.png").put("width", 2).put("height", 3).put("bytes", 123))
                .attach("file", JSONObject().put("attachmentId", "b").put("name", "doc.txt").put("bytes", 10))))
        val remaining = SessionRows.MAX_UTF16 - utf16(window(0).items())
        val exact = window(remaining)
        assertEquals(0, exact["windowStart"])
        assertEquals(SessionRows.MAX_UTF16, utf16(exact.items()))
        val over = window(remaining + 1)
        assertEquals(1, over["windowStart"])
        assertTrue(utf16(over.items()) < SessionRows.MAX_UTF16)
    }

    @Test fun oversizedAttachmentGroupsPreserveUserTextAndNeverSendPartialIds() {
        val many = user(0, "caption").attach("image", JSONObject().put("attachmentId", "img").put("mediaType", "image/png"))
        repeat(SessionRows.MAX_ATTACHMENTS_PER_ROW - 1) { many.attach("file", JSONObject()) }
        val atLimit = rows(follow(listOf(many))).items().single()
        assertEquals(SessionRows.MAX_ATTACHMENTS_PER_ROW - 1, (atLimit["files"] as List<*>).size)
        many.attach("file", JSONObject())
        val large = user(1, "caption")
            .attach("file", JSONObject().put("attachmentId", "a".repeat(SessionRows.MAX_UTF16)))
        val snapshot = rows(follow(listOf(many, large)))
        assertEquals(false, snapshot["truncated"])
        assertEquals(2, snapshot.items().size)
        for (item in snapshot.items()) {
            assertEquals("caption", item["text"])
            assertEquals(true, item["attachmentsTruncated"])
            assertFalse(item.containsKey("images"))
            assertFalse(item.containsKey("files"))
        }
    }

    @Test fun durableCallsPreserveDispatchIdentityAndOnlyDisplayFailureFields() {
        val longReason = "x".repeat(SessionRows.MAX_FIELD_UTF16 + 7)
        val first = user(0, "hello").apply {
            getJSONObject("event").getJSONObject("data").getJSONObject("source").put("rpcId", "r1")
        }
        fun call(seq: Int, run: String) = event(seq, "tool/call", JSONObject()
            .put("name", "mcp__phone__task").put("phoneRunId", run).put("callId", "same"))
        val result = event(4, "tool/result", JSONObject()
            .put("error", JSONObject().put("name", "Failure").put("code", "BLOCKED").put("reason", longReason)
                .put("provider", "not-displayable"))
            .put("message", JSONObject().put("role", "tool").put("id", "result").put("toolCallId", "same"))
            .put("meta", JSONObject().put("session", "not-displayable"))).apply {
                getJSONObject("event").put("sourceEventSeqs", JSONArray().put(1))
            }
        val items = rows(follow(listOf(
            first, call(1, "run1"),
            event(2, "approval/asked", JSONObject().put("id", "decision").put("callId", "same")),
            event(3, "approval/decided", JSONObject().put("id", "decision").put("outcome", "rejected")),
            result, call(5, "run2"),
        ))).items()
        assertEquals("r1", items.first()["requestId"])
        assertEquals(listOf(1, 5), items.drop(1).map { it["callSeq"] })
        assertEquals(listOf("run1", "run2"), items.drop(1).map { it["phoneRunId"] })
        assertEquals(listOf("DENIED", "RUNNING"), items.drop(1).map { it["status"] })
        assertEquals("REJECTED", items[1]["approvalOutcome"])
        assertFalse(items[2].containsKey("approvalOutcome"))
        assertFalse(items[2].containsKey("failure"))
        val failure = items[1]["failure"] as Map<*, *>
        assertEquals(setOf("name", "code", "reason", "reasonTruncated"), failure.keys)
        assertEquals("BLOCKED", failure["code"])
        assertEquals(true, failure["reasonTruncated"])
        assertEquals(SessionRows.MAX_FIELD_UTF16, (failure["reason"] as String).length)
        assertFalse(items.toString().contains("not-displayable"))
    }

    @Test fun noticeDetailsAndFailureParticipateInTheWindowBudget() {
        val longText = "x".repeat(SessionRows.MAX_FIELD_UTF16 + 1)
        val notice = user(2, "summary").apply {
            val data = getJSONObject("event").getJSONObject("data")
            data.put("source", JSONObject().put("kind", "subagent-settled").put("senderSessionId", "child"))
            data.getJSONArray("content").put(JSONObject().put("type", "text").put("text", longText))
        }
        val error = JSONObject().put("code", "RATE").put("status", 429).put("message", longText)
            .put("private", "not-displayable")
        val end = event(3, "turn/end", JSONObject().put("turn", 1)
            .put("reason", JSONObject().put("kind", "error").put("error", error)))
        val snapshot = rows(follow(listOf(user(0, "old"), user(1, longText), notice, end)))
        val items = snapshot.items()
        assertEquals(2, snapshot["windowStart"])
        assertEquals("child", items[0]["senderSessionId"])
        assertEquals("summary", items[0]["text"])
        assertEquals(true, items[0]["detailsTruncated"])
        assertTrue((items[0]["details"] as String).endsWith(SessionRows.TRUNCATION_MARKER))
        val failure = items[1]["failure"] as Map<*, *>
        assertEquals(setOf("code", "status", "message", "messageTruncated"), failure.keys)
        assertEquals(429, failure["status"])
        assertEquals(true, failure["messageTruncated"])
        assertEquals(SessionRows.MAX_FIELD_UTF16, (failure["message"] as String).length)
        assertFalse(items.toString().contains("not-displayable"))
    }

    @Test
    fun projectsAllDurableTypesAndTheLiveDraftTailInOrder() {
        val signature = JSONObject().put("v", 1).put("phase", "final_answer").put("id", "final").toString()
        val assistantData = JSONObject()
            .put("turn", 1)
            .put("step", 1)
            .put(
                "message",
                JSONObject()
                    .put("id", "message")
                    .put("role", "assistant")
                    .put(
                        "content",
                        JSONArray()
                            .put(JSONObject().put("type", "text").put("text", "answer"))
                            .put(JSONObject().put("type", "reasoning").put("text", "reason"))
                            .put(
                                JSONObject().put("type", "tool-call")
                                    .put("id", "call").put("name", "read").put("arguments", "{}"),
                            ),
                    )
                    .put(
                        "source",
                        JSONObject().put("kind", "model").put("model", "model-a").put(
                            "replayState",
                            JSONObject().put(
                                "response",
                                JSONObject().put("kind", "pi-ai").put("version", 2),
                            ).put(
                                "blocks",
                                JSONArray()
                                    .put(JSONObject().put("type", "text").put("textSignature", signature))
                                    .put(JSONObject().put("type", "reasoning"))
                                    .put(JSONObject().put("type", "toolCall")),
                            ),
                        ),
                    ),
            )
        val records = listOf(
            user(0, "hello"),
            event(1, "assistant/message", assistantData),
            event(2, "tool/call", JSONObject().put("turn", 1).put("step", 1)
                .put("callId", "call").put("name", "read").put("arguments", "{}")),
            event(
                3,
                "tool/result",
                JSONObject().put("turn", 1).put("step", 1).put(
                    "message",
                    JSONObject().put("id", "result").put("role", "tool").put("toolCallId", "call")
                        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "done"))),
                ),
            ).let { result ->
                // The result's source event identifies the dispatched call.
                JSONObject(result.toString()).put("sourceEventSeqs", JSONArray().put(2))
            },
            event(4, "turn/end", JSONObject().put("turn", 1)
                .put("reason", JSONObject().put("kind", "aborted"))),
        )
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(*records.toTypedArray())))
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(stream(JSONObject().put("type", "start").put("attemptId", "draft")
                .put("revision", 1).put("turn", 2).put("step", 1).put("startedAfterSeq", 4))),
        )
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(chunk(2, 0, JSONObject().put("type", "text-delta").put("index", 0).put("text", "draft"))),
        )
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(chunk(3, 1, JSONObject().put("type", "reasoning-delta").put("index", 1).put("text", "think"))),
        )
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(chunk(4, 2, JSONObject().put("type", "tool-call-delta").put("index", 2)
                .put("id", "draft-call").put("name", "write").put("argumentsDelta", "{\"x\":"))),
        )

        val rows = rows(follow)
        assertEquals(7, rows["generation"])
        assertEquals("s", rows["session"])
        assertEquals(4, rows["cursor"])
        assertEquals(4, rows["revision"])
        assertEquals(true, rows["ready"])
        assertEquals(4, rows["durableLength"])
        assertEquals(6, rows["totalLength"])
        assertEquals(0, rows["windowStart"])
        assertEquals(false, rows["truncated"])
        val items = rows.items()
        assertEquals(listOf("user", "assistant", "tool", "notice", "assistant", "tool"), items.map { it["type"] })
        assertEquals(listOf("u0", "m1.1", "tool-call:2:call", "n4", "m2.1", "tdraft-call"), items.map { it["key"] })
        assertEquals("hello", items[0]["text"])
        assertEquals("user", items[0]["sourceKind"])
        assertEquals(1_000L, items[0]["time"])
        assertEquals("a1", items[1]["id"])
        assertEquals("answer", items[1]["text"])
        assertEquals("reason", items[1]["reasoning"])
        assertEquals(true, items[1]["isFinalAnswer"])
        assertEquals("model-a", items[1]["model"])
        assertEquals(1, items[1]["turn"])
        assertEquals(1, items[1]["step"])
        assertEquals(false, items[1]["streaming"])
        assertEquals(1_001L, items[1]["time"])
        assertEquals(false, items[1]["screenLine"])
        assertFalse(items[1].containsKey("usage"))
        assertEquals("call", items[2]["callId"])
        assertEquals("SUCCEEDED", items[2]["status"])
        assertEquals("done", items[2]["resultText"])
        assertEquals(1, items[2]["seq"])
        assertEquals("aborted", items[3]["kind"])
        assertEquals("Stopped", items[3]["text"])
        assertEquals("ddraft", items[4]["id"])
        assertEquals(2, items[4]["turn"])
        assertEquals(1, items[4]["step"])
        assertEquals(true, items[4]["streaming"])
        assertEquals("think", items[4]["reasoning"])
        assertEquals(false, items[4]["screenLine"])
        assertFalse(items[4].containsKey("time"))
        assertFalse(items[4].containsKey("usage"))
        assertEquals("STREAMING", items[5]["status"])
        assertEquals("{\"x\":", items[5]["arguments"])
        assertThrows(UnsupportedOperationException::class.java) { (rows["items"] as MutableList<*>).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (items[0] as MutableMap<String, Any?>).clear() }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun assistantRowsProjectOptionalTimeScreenLineAndWhitelistedUsage() {
        val fullUsage = JSONObject()
            .put("inputTokens", 10)
            .put("outputTokens", 20)
            .put("totalTokens", 30)
            .put("cacheReadTokens", 4)
            .put("cacheWriteTokens", 5)
            .put("reasoningTokens", 6)
            .put("unknownTokens", 99)
        val malformedUsage = JSONObject()
            .put("inputTokens", 10)
            .put("outputTokens", 20)
            .put("totalTokens", "30")
            .put("cacheReadTokens", 4.5)
            .put("cacheWriteTokens", true)
            .put("reasoningTokens", 6L)
        val minimalUsage = JSONObject().put("totalTokens", 7)
        val rows = rows(
            follow(
                listOf(
                    user(0, "hello"),
                    event(1, "assistant/message", assistantMessageData(1, "full", usage = fullUsage)),
                    event(2, "assistant/message", assistantMessageData(2, "malformed", usage = malformedUsage)),
                    event(3, "assistant/message", assistantMessageData(3, "minimal", usage = minimalUsage)),
                    event(4, "assistant/message", assistantMessageData(4, "screen", id = "screen:brief", saidAtUtc = 42_000L)),
                    event(5, "assistant/message", assistantMessageData(5, "plain", saidAtUtc = 99_000L)),
                ),
            ),
        )
        val items = rows.items()
        assertEquals(6, items.size)

        val full = items[1]
        assertEquals(1_001L, full["time"])
        assertEquals(false, full["screenLine"])
        val usage = full["usage"] as Map<String, Any?>
        assertEquals(
            mapOf(
                "inputTokens" to 10,
                "outputTokens" to 20,
                "totalTokens" to 30,
                "cacheReadTokens" to 4,
                "cacheWriteTokens" to 5,
                "reasoningTokens" to 6,
            ),
            usage,
        )
        assertTrue(usage.values.all { it is Int })
        assertThrows(UnsupportedOperationException::class.java) { (full["usage"] as MutableMap<*, *>).clear() }

        assertEquals(
            mapOf("inputTokens" to 10, "outputTokens" to 20, "reasoningTokens" to 6),
            items[2]["usage"],
        )
        assertEquals(
            mapOf("inputTokens" to 0, "outputTokens" to 0, "totalTokens" to 7),
            items[3]["usage"],
        )

        val screen = items[4]
        assertEquals(true, screen["screenLine"])
        assertEquals(42_000L, screen["time"])
        assertFalse(screen.containsKey("usage"))

        val plain = items[5]
        assertEquals(false, plain["screenLine"])
        assertEquals(1_005L, plain["time"])
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun assistantRowsOnlyExposeTheWhitelistedMetadataFields() {
        val durableRows = rows(
            follow(
                listOf(
                    user(0, "hello"),
                    event(
                        1,
                        "assistant/message",
                        assistantMessageData(1, "answer", usage = JSONObject().put("inputTokens", 1).put("outputTokens", 2)),
                    ),
                ),
            ),
        )
        val durable = durableRows.items()[1]
        assertEquals(
            setOf(
                "type", "key", "id", "seq", "turn", "step", "time", "text", "reasoning", "streaming",
                "interrupted", "isFinalAnswer", "screenLine", "model", "usage",
            ),
            durable.keys,
        )
        val usage = durable["usage"] as Map<String, Any?>
        assertEquals(1, durable["turn"])
        assertEquals(1, durable["step"])
        assertEquals(setOf("inputTokens", "outputTokens"), usage.keys)
        assertEquals(mapOf("inputTokens" to 1, "outputTokens" to 2), usage)

        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot()))
        startDraft(epoch, "live", 1, "draft")
        val draft = draftItems(checkNotNull(SessionRows.draft(follow.transcript))).single()
        assertEquals(
            setOf(
                "type", "key", "id", "seq", "turn", "step", "text", "reasoning", "streaming",
                "interrupted", "isFinalAnswer", "screenLine", "model",
            ),
            draft.keys,
        )
        assertEquals(false, draft["screenLine"])
        assertEquals(1, draft["turn"])
        assertEquals(1, draft["step"])
        assertFalse(draft.containsKey("time"))
        assertFalse(draft.containsKey("usage"))
    }

    @Test
    fun assistantMetadataCountsTowardTheRowUtf16Budget() {
        val fullUsage = JSONObject()
            .put("inputTokens", 10)
            .put("outputTokens", 20)
            .put("totalTokens", 30)
            .put("cacheReadTokens", 4)
            .put("cacheWriteTokens", 5)
            .put("reasoningTokens", 6)
        val partialUsage = JSONObject().put("inputTokens", 10).put("outputTokens", 20)
        fun assistantRows(textLength: Int, usage: JSONObject?): List<JSONObject> = listOf(user(0, "hello")) +
            (1..4).map { seq ->
                event(seq, "assistant/message", assistantMessageData(seq, "x".repeat(textLength), usage = usage))
            }

        // Each of these assistants has 100 units of keys and values besides
        // its text (including turn and step). Four rows exactly fill the window.
        val timed = rows(follow(assistantRows(59_900, null)))
        assertEquals(2, rows(follow(assistantRows(59_901, null)))["windowStart"])
        assertEquals(1, timed["windowStart"])
        assertEquals(true, timed["truncated"])
        assertEquals(4, timed.items().size)
        assertEquals(listOf("m1.1", "m1.2", "m1.3", "m1.4"), timed.items().map { it["key"] })

        // 59,850 fits everything with input/output usage only, but all six usage keys
        // cost enough to drop the two oldest rows after turn/step are counted.
        val partial = rows(follow(assistantRows(59_850, partialUsage)))
        assertEquals(0, partial["windowStart"])
        assertEquals(false, partial["truncated"])
        assertEquals(5, partial.items().size)

        val full = rows(follow(assistantRows(59_850, fullUsage)))
        assertEquals(2, full["windowStart"])
        assertEquals(true, full["truncated"])
        assertEquals(3, full.items().size)
        assertEquals(listOf("m1.2", "m1.3", "m1.4"), full.items().map { it["key"] })
    }

    @Test
    fun emptySessionHasAnEmptyWindowAndZeroDurableLength() {
        val notReady = rows(SessionFollow("s"))
        assertEquals(false, notReady["ready"])
        val rows = rows(follow(emptyList()))
        assertEquals(-1, rows["cursor"])
        assertEquals(0, rows["revision"])
        assertEquals(true, rows["ready"])
        assertEquals(0, rows["durableLength"])
        assertEquals(0, rows["totalLength"])
        assertEquals(0, rows["windowStart"])
        assertEquals(false, rows["truncated"])
        assertTrue(rows.items().isEmpty())
    }

    @Test
    fun rowLimitDropsOldestRowsAndKeepsTheOriginalDurableLength() {
        val rows = rows(follow((0..500).map { user(it, "row $it") }))
        assertEquals(500, rows.items().size)
        assertEquals(501, rows["durableLength"])
        assertEquals(501, rows["totalLength"])
        assertEquals(1, rows["windowStart"])
        assertEquals(true, rows["truncated"])
        assertEquals("u1", rows.items().first()["key"])
        assertEquals("u500", rows.items().last()["key"])
    }

    @Test
    fun utf16LimitDropsTheOldestRowsWithoutSplittingText() {
        val rows = rows(follow((0..4).map { user(it, "${'a' + it}".repeat(SessionRows.MAX_FIELD_UTF16)) }))
        assertEquals(3, rows.items().size)
        assertEquals(5, rows["durableLength"])
        assertEquals(5, rows["totalLength"])
        assertEquals(2, rows["windowStart"])
        assertEquals(true, rows["truncated"])
        assertEquals("u2", rows.items().first()["key"])
        assertEquals(SessionRows.MAX_FIELD_UTF16, (rows.items().first()["text"] as String).length)

        val oversized = rows(follow(listOf(user(0, "x".repeat(SessionRows.MAX_UTF16)))))
        assertEquals(1, oversized.items().size)
        assertEquals(1, oversized["durableLength"])
        assertEquals(false, oversized["truncated"])
        assertEquals(true, oversized.items().single()["textTruncated"])
        assertEquals(SessionRows.MAX_FIELD_UTF16, (oversized.items().single()["text"] as String).length)
        assertTrue((oversized.items().single()["text"] as String).endsWith(SessionRows.TRUNCATION_MARKER))
    }

    @Test fun surrogateSafeTextTruncationCountsTheActualSerializedLength() {
        val snapshot = rows(follow(listOf(
            user(0, "x".repeat(59_836)),
            user(1, "x".repeat(SessionRows.MAX_FIELD_UTF16)),
            user(2, "x".repeat(SessionRows.MAX_FIELD_UTF16)),
            user(3, "x".repeat(59_986) + "🌙" + "x".repeat(13)),
        )))
        assertEquals(59_999, snapshot.items().last()["text"].toString().length)
        assertEquals(SessionRows.MAX_UTF16, utf16(snapshot.items()))
        assertEquals(0, snapshot["windowStart"])
        assertEquals(false, snapshot["truncated"])
    }

    @Test fun surrogateSafeSplitResultTruncationCountsTheActualSerializedLength() {
        val prefixLength = SessionRows.MAX_FIELD_UTF16 - SessionRows.TRUNCATION_MARKER.length
        val result = event(3, "tool/result", JSONObject().put(
            "message", JSONObject().put("role", "tool").put("id", "result").put("toolCallId", "call")
                .put("content", JSONArray()
                    .put(JSONObject().put("type", "text").put("text", "x".repeat(prefixLength - 1) + "🌙".first()))
                    .put(JSONObject().put("type", "text").put("text", "🌙".last() + "x".repeat(13)))),
        ))
        fun window(firstLength: Int) = rows(follow(listOf(
            user(0, "x".repeat(firstLength)),
            user(1, "x".repeat(SessionRows.MAX_FIELD_UTF16)),
            user(2, "x".repeat(SessionRows.MAX_FIELD_UTF16)),
            result,
        )))
        val remaining = SessionRows.MAX_UTF16 - utf16(window(0).items())
        val exact = window(remaining)
        assertEquals(SessionRows.MAX_FIELD_UTF16 - 1, exact.items().last()["resultText"].toString().length)
        assertEquals(SessionRows.MAX_UTF16, utf16(exact.items()))
        assertEquals(0, exact["windowStart"])
        assertEquals(1, window(remaining + 1)["windowStart"])
    }

    @Test fun truncationKeepsWholeCodePointsInUserTextAndSplitToolResults() {
        val marker = SessionRows.TRUNCATION_MARKER
        val limit = SessionRows.MAX_FIELD_UTF16 - marker.length
        val tail = "z".repeat(marker.length + 1)
        val emoji = "🌙"
        fun textPart(value: String) = JSONObject().put("type", "text").put("text", value)
        for (room in 0..2) {
            val prefix = "x".repeat(limit - room)
            val content = JSONArray()
                .put(textPart(prefix + emoji.first()))
                .put(JSONObject().put("type", "image"))
                .put(textPart(emoji.last() + tail))
            val result = event(1, "tool/result", JSONObject().put("turn", 1).put("step", 1).put(
                "message", JSONObject().put("id", "r").put("role", "tool")
                    .put("toolCallId", "call").put("content", content),
            ))
            val items = rows(follow(listOf(user(0, prefix + emoji + tail), result))).items()
            val expected = prefix + (if (room == 2) emoji else "") + marker
            assertEquals(true, items.first()["textTruncated"])
            assertEquals(true, items.last()["resultTruncated"])
            assertEquals(expected, items.first()["text"])
            assertEquals(expected, items.last()["resultText"])
        }
    }

    @Test
    fun tooLargeToolResultKeepsTheRowAndTruncatesOnlyItsField() {
        val result = event(
            2,
            "tool/result",
            JSONObject().put("turn", 1).put("step", 2).put(
                "message",
                JSONObject().put("id", "result").put("role", "tool").put("toolCallId", "call")
                    .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "x".repeat(1_000_000)))),
            ),
        )
        val rows = rows(follow(listOf(user(0, "hello"), assistant(1, "answer"), result)))
        val items = rows.items()
        assertEquals(listOf("u0", "m1.1", "tcall"), items.map { it["key"] })
        assertEquals(3, rows["totalLength"])
        assertEquals(0, rows["windowStart"])
        assertEquals(false, rows["truncated"])
        val tool = items[2]
        assertEquals(true, tool["resultTruncated"])
        assertEquals(SessionRows.MAX_FIELD_UTF16, (tool["resultText"] as String).length)
        assertTrue((tool["resultText"] as String).endsWith(SessionRows.TRUNCATION_MARKER))
        val utf16 = tool.entries.fold(0L) { sum, (name, value) ->
            sum + name.length + ((value as? String)?.length ?: 0)
        }
        assertTrue(utf16 <= SessionRows.MAX_UTF16)
    }

    private var streamRevision = 0

    @Suppress("UNCHECKED_CAST")
    private fun draftItems(map: Map<*, *>): List<Map<String, Any?>> = map["items"] as List<Map<String, Any?>>

    private fun startDraft(epoch: SessionFollow.Epoch, attempt: String, turn: Int, text: String) {
        val revision = ++streamRevision
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(stream(JSONObject().put("type", "start").put("attemptId", attempt)
                .put("revision", revision).put("turn", turn).put("step", 1).put("startedAfterSeq", -1))),
        )
        assertEquals(
            SessionFollow.Result.APPLIED,
            epoch.accept(chunk(++streamRevision, 0, JSONObject().put("type", "text-delta").put("index", 0).put("text", text), attempt)),
        )
    }

    @Test
    fun draftReturnsOnlyTheLiveTailAndIgnoresDurableHistoryWindowPressure() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot(*Array(501) { user(it, "row $it") })))
        startDraft(epoch, "live", 2, "draft")
        assertEquals(2, follow.revision)
        assertEquals(502, follow.transcript.items.size)
        assertEquals(501, (follow.transcript.items as LiveChatItems).durableLength)
        val draft = checkNotNull(SessionRows.draft(follow.transcript))
        assertEquals(500, draft["durableCursor"])
        assertEquals(false, draft["truncated"])
        val items = draftItems(draft)
        assertEquals(listOf("assistant"), items.map { it["type"] })
        assertEquals("draft", items.single()["text"])
        assertEquals(true, items.single()["streaming"])
        assertThrows(UnsupportedOperationException::class.java) { (draft["items"] as MutableList<*>).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (items.single() as MutableMap<String, Any?>).clear() }
    }

    @Test
    fun draftFieldTruncationKeepsTheRowAndDoesNotReportMissingDraftRows() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot()))
        startDraft(epoch, "live", 1, "x".repeat(SessionRows.MAX_FIELD_UTF16 + 1))
        val draft = checkNotNull(SessionRows.draft(follow.transcript))
        assertEquals(false, draft["truncated"])
        val item = draftItems(draft).single()
        assertEquals(true, item["textTruncated"])
        assertEquals(SessionRows.MAX_FIELD_UTF16, (item["text"] as String).length)
        assertTrue((item["text"] as String).endsWith(SessionRows.TRUNCATION_MARKER))
    }

    @Test
    fun draftRowLimitDropsOnlyTheOldestDraftRows() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot()))
        repeat(SessionRows.MAX_ROWS + 1) { turn -> startDraft(epoch, "live$turn", turn + 1, "draft $turn") }
        val draft = checkNotNull(SessionRows.draft(follow.transcript))
        assertEquals(true, draft["truncated"])
        val items = draftItems(draft)
        assertEquals(SessionRows.MAX_ROWS, items.size)
        assertEquals("draft 1", items.first()["text"])
        assertEquals("draft 500", items.last()["text"])
    }

    @Test
    fun draftUtf16LimitMarksOmittedRowsRatherThanFieldTruncation() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(snapshot()))
        repeat(5) { turn -> startDraft(epoch, "live$turn", turn + 1, "x".repeat(SessionRows.MAX_FIELD_UTF16)) }
        val draft = checkNotNull(SessionRows.draft(follow.transcript))
        assertEquals(true, draft["truncated"])
        val items = draftItems(draft)
        assertTrue(items.size in 1 until 5)
        assertTrue(items.all { it["textTruncated"] == null })
    }

    @Test
    fun historyPrependMovesTheSharedAssistantKeyWithoutLosingTurnOrStep() {
        fun message(seq: Int, text: String) = event(seq, "assistant/message",
            assistantMessageData(seq, text).put("turn", 7).put("step", 3))
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        val tail = snapshot(message(2, "newer")).put("cursor", 2).put("hasMore", true)
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(tail))
        assertEquals("m7.3", rows(follow).items().single()["key"])

        val earlier = SessionLogEvent.fromJson(message(1, "older").getJSONObject("event"))
        follow.transcript.prependHistory(HistoryPage(listOf(earlier), hasMore = false))
        val items = rows(follow).items()
        assertEquals(listOf("a1", "a2"), items.map { it["id"] })
        assertEquals(listOf("m7.3", "a2"), items.map { it["key"] })
        assertEquals(listOf("older", "newer"), items.map { it["text"] })
        assertEquals(listOf(7, 7), items.map { it["turn"] })
        assertEquals(listOf(3, 3), items.map { it["step"] })
        assertEquals(2, follow.transcript.cursor)
    }

    @Test
    fun historyPrependKeepsTurnAndStepOnDraftWhenItsKeyIsAlreadyCommitted() {
        val follow = SessionFollow("s")
        val epoch = follow.begin()
        val tail = snapshot(user(1, "prompt")).put("cursor", 1).put("hasMore", true)
        assertEquals(SessionFollow.Result.APPLIED, epoch.accept(tail))
        startDraft(epoch, "live", 4, "draft")
        fun draft() = draftItems(checkNotNull(SessionRows.draft(follow.transcript))).single()
        assertEquals("m4.1", draft()["key"])

        val committed = event(0, "assistant/message", assistantMessageData(0, "older")
            .put("turn", 4).put("step", 1))
        follow.transcript.prependHistory(HistoryPage(
            listOf(SessionLogEvent.fromJson(committed.getJSONObject("event"))), hasMore = false,
        ))
        assertEquals(listOf("m4.1", "u1", "dlive"), rows(follow).items().map { it["key"] })
        val row = draft()
        assertEquals("dlive", row["key"])
        assertEquals(4, row["turn"])
        assertEquals(1, row["step"])
    }

    @Test
    fun draftWithoutALiveTailIsEmptyAndNotTruncated() {
        val follow = follow(listOf(user(0, "hello")))
        val draft = checkNotNull(SessionRows.draft(follow.transcript))
        assertEquals(0, draft["durableCursor"])
        assertEquals(false, draft["truncated"])
        assertTrue(draftItems(draft).isEmpty())
    }

    @Test
    fun closedOrUnsubscribedTransportReadReturnsNullWithoutWireSideEffects() {
        MockWebServer().use { server ->
            val transport = SessionTransport(server.url("/").toString(), onPublish = {})
            transport.use {
                val unsubscribed = CountDownLatch(1)
                var missing: SessionWatch? = SessionWatch("s")
                it.readRows(SessionWatch("s")) { watch -> missing = watch; unsubscribed.countDown() }
                assertTrue(unsubscribed.await(5, TimeUnit.SECONDS))
                assertNull(missing)
                assertEquals(0, server.requestCount)
                it.close()
                val closed = CountDownLatch(1)
                var retired: SessionWatch? = SessionWatch("s")
                it.readRows(SessionWatch("s")) { watch -> retired = watch; closed.countDown() }
                assertTrue(closed.await(5, TimeUnit.SECONDS))
                assertNull(retired)
                assertEquals(0, server.requestCount)
            }
        }
    }

    @Test
    fun queuedReadStillCompletesWhenCloseRunsBeforeTheQueueIsReleased() {
        MockWebServer().use { server ->
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            val transport = SessionTransport(
                server.url("/").toString(),
                onConnectionStarted = {
                    started.countDown()
                    release.await(5, TimeUnit.SECONDS)
                },
                onPublish = {},
            )
            transport.use {
                val watch = SessionWatch("s")
                it.subscribe(watch)
                assertTrue(started.await(5, TimeUnit.SECONDS))
                val completed = CountDownLatch(1)
                var result: SessionWatch? = SessionWatch("s")
                it.readRows(watch) { read -> result = read; completed.countDown() }
                it.close()
                release.countDown()
                assertTrue(completed.await(5, TimeUnit.SECONDS))
                assertNull(result)
                assertEquals(0, server.requestCount)
            }
        }
    }
}

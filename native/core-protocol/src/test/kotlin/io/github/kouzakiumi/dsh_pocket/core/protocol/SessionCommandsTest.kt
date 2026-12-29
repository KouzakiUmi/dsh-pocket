package io.github.kouzakiumi.dsh_pocket.core.protocol

import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionLogEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatTranscript
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SessionCommandsTest {

    private data class RecordedCall(val endpoint: String, val args: JsonObject)

    private class FakeRpc(
        private val handler: suspend (String, JsonObject) -> JsonElement? = { _, _ -> JsonNull },
    ) : SessionRpc {
        val calls = mutableListOf<RecordedCall>()

        override suspend fun call(endpoint: String, args: JsonObject): JsonElement? {
            calls.add(RecordedCall(endpoint, args))
            return handler(endpoint, args)
        }

        val endpoints: List<String> get() = calls.map { it.endpoint }
    }

    @Test fun rc1QueueResumeIsOneSessionOnlyWriteEvenOnLostReceipt(): Unit = runBlocking {
        assertFalse(sessionReleaseAtLeast("0.4.0-beta.9"))
        assertFalse(sessionReleaseAtLeast("0.4.0-rc.0"))
        assertTrue(sessionReleaseAtLeast("0.4.0-rc.1"))
        assertTrue(sessionReleaseAtLeast("0.4.0"))
        val rpc = FakeRpc { _, _ -> throw DshTransportException("lost") }
        assertTrue(runCatching { SessionCommands("s", rpc).resumeQueue() }.exceptionOrNull() is DshTransportException)
        assertEquals(listOf("session/resumeQueue"), rpc.endpoints)
        assertEquals(buildJsonObject { putJsonObject("request") { put("sessionId", "s") } }, rpc.calls.single().args)
    }

    @Test fun explicitContinuationHasNoContentAndNormalPromptsStillRequireInput(): Unit = runBlocking {
        val rpc = FakeRpc()
        val commands = SessionCommands("parent", rpc)
        assertTrue(runCatching { commands.prompt("  ") }.isFailure)
        commands.continueConversation()
        val call = rpc.calls.single()
        assertEquals("session/prompt", call.endpoint)
        val request = call.args.getValue("request") as JsonObject
        assertEquals(JsonPrimitive("parent"), request["sessionId"])
        assertEquals(JsonPrimitive("queue"), request["mode"])
        assertEquals(buildJsonArray {}, request["content"])
        assertTrue((request["requestId"] as JsonPrimitive).content.isNotBlank())
        assertTrue(runCatching { commands.continueConversation(" ") }.isFailure)
        val replay = (request["requestId"] as JsonPrimitive).content
        commands.continueConversation(replay)
        assertEquals(listOf(call, call), rpc.calls)
    }

    @Test fun imageReadsPreserveOnlyTheKnownCoordinateMapping(): Unit = runBlocking {
        val raw = JSONObject("""{"attachmentId":"a","mediaType":"image/png","other":"ignore",
            "originalDimensions":{"width":2,"height":3,"path":"ignore"},"coordinateSpace":{"width":4.5,"height":5}}""")
        val image = ImageAttachment.fromJson(raw)
        val rpc = FakeRpc { _, args ->
            assertEquals(kotlinx.serialization.json.Json.parseToJsonElement("""{"request":{"sessionId":"s","attachment":{
                "attachmentId":"a","mediaType":"image/png","originalDimensions":{"width":2,"height":3},
                "coordinateSpace":{"width":4.5,"height":5}}}}"""), args)
            buildJsonObject { put("data", "AQID") }
        }
        assertTrue(SessionCommands("s", rpc).image(image).contentEquals(byteArrayOf(1, 2, 3)))
        raw.getJSONObject("coordinateSpace").put("height", "5")
        assertEquals(null, ImageAttachment.fromJson(raw).coordinateSpace)
        assertEquals(1, rpc.calls.size)
    }

    @Test fun imageReadsSendOnlyTheReferenceAndRetryOldGatewaysById(): Unit = runBlocking {
        val image = ImageAttachment("a", "image/png", bytes = 3, raw = JSONObject().put("private", true))
        val rpc = FakeRpc { endpoint, args ->
            assertEquals("session/attachment", endpoint)
            val request = args["request"] as JsonObject
            assertEquals(JsonPrimitive("s"), request["sessionId"])
            if ("attachment" in request) {
                assertEquals(setOf("attachmentId", "mediaType", "bytes"), (request["attachment"] as JsonObject).keys)
                throw DshRemoteException("gateway/input-invalid", "unknown field")
            }
            assertEquals(JsonPrimitive("a"), request["attachmentId"])
            buildJsonObject { put("data", "AQID") }
        }
        assertTrue(SessionCommands("s", rpc).image(image).contentEquals(byteArrayOf(1, 2, 3)))
        assertEquals(2, rpc.calls.size)
    }

    @Test fun aFileNeedsAPlainNameAndAConfirmedReceipt(): Unit = runBlocking {
        val rpc = FakeRpc { _, _ -> buildJsonObject { put("receiptId", false) } }
        val commands = SessionCommands("s", rpc)
        for (bad in listOf("", " ", ".", "..", "/root/file", "..\\file", "name\n")) {
            assertTrue(runCatching { commands.stageFile(bad, byteArrayOf(1)) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(runCatching { commands.stageFile("a", byteArrayOf()) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(rpc.calls.isEmpty())
        assertTrue(runCatching { commands.stageFile("a", byteArrayOf(1)) }.exceptionOrNull() is DshProtocolException)
        assertEquals(listOf("fileUploads/upload"), rpc.endpoints)
    }

    @Test fun hostCommandUsesTheSelectedAgentAndRequiresAcknowledgement(): Unit = runBlocking {
        val rpc = FakeRpc { endpoint, _ ->
            kotlinx.serialization.json.Json.parseToJsonElement(
                if (endpoint == "commands/list") """[{"name":"plan"},{"name":"export"},{"name":"plan"}]"""
                else """{"result":{"kind":"success","text":"ack"}}""",
            )
        }
        val commands = SessionCommands("selected", rpc)
        assertEquals(listOf("plan"), commands.commandNames())
        assertEquals("ack", commands.executeCommand("/plan help"))
        assertEquals(listOf("commands/list", "commands/execute"), rpc.endpoints)
        assertEquals(JsonPrimitive("selected"), rpc.calls.last().args["agentId"])
        assertEquals(JsonPrimitive("/plan help"), rpc.calls.last().args["line"])
        assertEquals("[]", rpc.calls.last().args["submittedAttachments"].toString())
        assertTrue(runCatching { SessionCommands("s", FakeRpc()).executeCommand("/plan") }.isFailure)
    }

    @Test fun commandResponsesKeepRejectionsWithoutRelaxingSettingsChecks(): Unit = runBlocking {
        val rpc = FakeRpc { _, _ -> kotlinx.serialization.json.Json.parseToJsonElement(
            """{"commandId":"host-id","result":{"kind":"failure","text":"No goal to clear."}}""") }
        val commands = SessionCommands("selected", rpc)
        assertEquals(SessionCommandResult("host-id", false, "No goal to clear."),
            commands.executeCommandResult("/goal clear"))
        assertTrue(runCatching { commands.executeCommand("/permission auto") }.isFailure)
        assertEquals(listOf("commands/execute", "commands/execute"), rpc.endpoints)
        val missing = SessionCommands("s", FakeRpc { _, _ -> kotlinx.serialization.json.Json.parseToJsonElement(
            """{"result":{"kind":"error","text":"unknown"}}""") })
        assertEquals(SessionCommandResult(null, false, "unknown"), missing.executeCommandResult("/missing"))
    }

    @Test fun commandsRemainSeparateFromMessagesAndJoinByIdAcrossEarlierHistory() {
        val log = ChatTranscript()
        fun runEvent(seq: Int, id: String) = logEvent(seq, "command/run",
            JSONObject().put("commandId", id).put("name", "goal").put("args", " pause"))
        fun done(seq: Int, id: String, result: String) = logEvent(seq, "command/done",
            JSONObject().put("commandId", id).put("kind", result).put("text", "out-$id"))
        log.apply(runEvent(4, "second"))
        val firstView = log.commands
        assertFalse(firstView.single().done)
        log.apply(done(5, "first", "failure"))
        log.apply(done(6, "second", "success"))
        assertTrue(log.commands.single().success)
        assertFalse(firstView.single().done)
        log.apply(runEvent(2, "first"))
        val rows = log.commands
        assertEquals(listOf("first", "second"), rows.map { it.id })
        assertEquals("/goal pause", rows.first().line)
        assertEquals("out-first", rows.first().text)
        assertFalse(rows.first().success)
        assertTrue(rows.all { it.done })
        assertTrue(log.items.isEmpty())
    }

    private fun logEvent(seq: Int, type: String, data: JSONObject = JSONObject()): SessionLogEvent =
        SessionLogEvent.fromJson(
            JSONObject()
                .put("seq", seq)
                .put("time", 1760000000000L + seq)
                .put("type", type)
                .put("data", data),
        )

    private fun promptEvent(seq: Int, text: String): SessionLogEvent = logEvent(
        seq,
        "user/message",
        JSONObject()
            .put("id", "u$seq")
            .put("role", "user")
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
            .put("source", JSONObject().put("kind", "user").put("rpcId", "r$seq")),
    )

    private fun replyEvent(
        seq: Int,
        text: String,
        turn: Int = 1,
        toolCall: Boolean = false,
        interrupted: Boolean = false,
    ): SessionLogEvent {
        val content = JSONArray()
        if (text.isNotEmpty()) content.put(JSONObject().put("type", "text").put("text", text))
        if (toolCall) {
            content.put(
                JSONObject()
                    .put("type", "toolCall")
                    .put("id", "c$seq")
                    .put("name", "bash")
                    .put("arguments", JSONObject()),
            )
        }
        return logEvent(
            seq,
            "assistant/message",
            JSONObject()
                .put("turn", turn)
                .put("step", 1)
                .put("interrupted", interrupted)
                .put(
                    "message",
                    JSONObject()
                        .put("id", "m$seq")
                        .put("role", "assistant")
                        .put("content", content)
                        .put("source", JSONObject().put("kind", "assistant")),
                ),
        )
    }

    private fun turnEndEvent(seq: Int, kind: String, turn: Int = 1): SessionLogEvent = logEvent(
        seq,
        "turn/end",
        JSONObject()
            .put("turn", turn)
            .put("reason", JSONObject().put("kind", kind)),
    )

    private fun twoTurns(): List<SessionLogEvent> = listOf(
        logEvent(0, "permission/preset", JSONObject().put("preset", "workspace-write")),
        logEvent(1, "sandbox/mode", JSONObject().put("mode", "workspace-write")),
        logEvent(2, "approval/policy", JSONObject().put("policy", "ask")),
        logEvent(3, "agent/inbox/spliced", JSONObject().put("target", "next-turn")),
        logEvent(4, "turn/start", JSONObject().put("turn", 1)),
        logEvent(5, "agent/inbox/spliced", JSONObject().put("target", "next-turn")),
        logEvent(6, "step/start", JSONObject().put("turn", 1).put("step", 1)),
        logEvent(7, "system/message", JSONObject().put("turn", 1).put("step", 1)),
        promptEvent(8, "first prompt"),
        logEvent(9, "request/header"),
        logEvent(10, "session/title", JSONObject().put("title", "测试")),
        replyEvent(11, "这是测试回复。"),
        logEvent(12, "step/end", JSONObject().put("turn", 1).put("step", 1)),
        turnEndEvent(13, "completed"),
        logEvent(14, "session/title", JSONObject().put("title", "测试标题")),
        logEvent(15, "agent/inbox/spliced", JSONObject().put("target", "next-turn")),
        logEvent(16, "turn/start", JSONObject().put("turn", 2)),
        logEvent(17, "agent/inbox/spliced", JSONObject().put("target", "next-turn")),
        logEvent(18, "step/start", JSONObject().put("turn", 2).put("step", 1)),
        promptEvent(19, "second prompt"),
        replyEvent(20, "第二个回复", turn = 2),
        logEvent(21, "step/end", JSONObject().put("turn", 2).put("step", 1)),
        turnEndEvent(22, "completed", turn = 2),
    )

    private fun projectionsResponse(
        title: String? = null,
        nextStep: List<JsonObject> = emptyList(),
        nextTurn: List<JsonObject> = emptyList(),
    ): JsonObject = buildJsonObject {
        put("asOfSeq", 23)
        putJsonObject("values") {
            if (title != null) put("title", title)
            putJsonObject("inbox") {
                put("next-step", JsonArray(nextStep))
                put("next-turn", JsonArray(nextTurn))
            }
        }
    }

    @Test
    fun promptSendsExactWireFieldsWithImagesFilesRequestIdAndTimeZone() = runBlocking {
        val rpc = FakeRpc()
        val commands = SessionCommands("sess-main", rpc)
        val image = PromptImage.fromBytes(byteArrayOf(1, 2, 3), mediaType = "IMAGE/PNG", name = "shot.png")

        val returnedId = commands.prompt(
            text = "inspect this",
            images = listOf(image),
            fileReceiptIds = listOf("rcpt-1", "rcpt-2"),
            requestId = "req-fixed",
            mode = PromptMode.STEER,
            timeZone = "Asia/Shanghai",
        )

        assertEquals("req-fixed", returnedId)
        assertEquals(listOf("session/prompt"), rpc.endpoints)
        val expected = buildJsonObject {
            putJsonObject("request") {
                put("requestId", "req-fixed")
                put("sessionId", "sess-main")
                put("mode", "steer")
                putJsonArray("content") {
                    add(buildJsonObject { put("type", "text"); put("text", "inspect this") })
                    add(
                        buildJsonObject {
                            put("type", "image")
                            put("mediaType", "image/png")
                            put("data", "AQID")
                            put("name", "shot.png")
                        },
                    )
                    add(buildJsonObject { put("type", "file"); put("receiptId", "rcpt-1") })
                    add(buildJsonObject { put("type", "file"); put("receiptId", "rcpt-2") })
                }
                put("clientTimeZone", "Asia/Shanghai")
            }
        }
        assertEquals(expected, rpc.calls.single().args)
    }

    @Test
    fun promptAllowsAttachmentOnlyGeneratesRequestIdAndOmitsOptionalFields() = runBlocking {
        val rpc = FakeRpc()
        val commands = SessionCommands("sess-main", rpc)
        val id = commands.prompt(
            text = "",
            fileReceiptIds = listOf("rcpt-only"),
        )
        assertTrue(id.isNotBlank())
        val request = rpc.calls.single().args["request"] as JsonObject
        assertEquals(JsonPrimitive("sess-main"), request["sessionId"])
        assertEquals(JsonPrimitive("queue"), request["mode"])
        assertEquals(JsonPrimitive(id), request["requestId"])
        assertFalse(request.containsKey("clientTimeZone"))
        assertEquals(
            buildJsonArray {
                add(buildJsonObject { put("type", "file"); put("receiptId", "rcpt-only") })
            },
            request["content"],
        )
    }

    @Test
    fun promptPropagatesErrorsWithoutRetryOrSubagentFallback() = runBlocking {
        val rpc = FakeRpc { _, _ ->
            throw DshRemoteException("session/agent-busy", "owned by subagent")
        }
        val commands = SessionCommands("child-1", rpc)
        try {
            commands.prompt("hello", requestId = "req-1")
            fail("Expected DshRemoteException")
        } catch (e: DshRemoteException) {
            assertEquals("session/agent-busy", e.code)
        }
        assertEquals(listOf("session/prompt"), rpc.endpoints)
    }

    @Test
    fun cancelAndQueueOperationsSendExactWireBodies() = runBlocking {
        val rpc = FakeRpc()
        val commands = SessionCommands("sess-main", rpc)

        commands.cancel()
        commands.editQueueItem("q1", "updated prompt")
        commands.removeQueueItem("q2")
        commands.steerQueueItem("q3")

        assertEquals(
            listOf("session/cancel", "session/updateQueue", "session/updateQueue", "session/updateQueue"),
            rpc.endpoints,
        )
        assertEquals(
            buildJsonObject { putJsonObject("request") { put("sessionId", "sess-main") } },
            rpc.calls[0].args,
        )
        assertEquals(
            buildJsonObject {
                putJsonObject("request") {
                    put("sessionId", "sess-main")
                    put("itemId", "q1")
                    putJsonObject("action") {
                        put("kind", "edit")
                        putJsonArray("content") {
                            add(buildJsonObject { put("type", "text"); put("text", "updated prompt") })
                        }
                    }
                }
            },
            rpc.calls[1].args,
        )
        assertEquals(
            buildJsonObject {
                putJsonObject("request") {
                    put("sessionId", "sess-main")
                    put("itemId", "q2")
                    putJsonObject("action") { put("kind", "remove") }
                }
            },
            rpc.calls[2].args,
        )
        assertEquals(
            buildJsonObject {
                putJsonObject("request") {
                    put("sessionId", "sess-main")
                    put("itemId", "q3")
                    putJsonObject("action") { put("kind", "steer") }
                }
            },
            rpc.calls[3].args,
        )
    }

    @Test
    fun rejectInvalidInputsBeforeSendingRpc() = runBlocking {
        val rpc = FakeRpc()
        expectIllegalArgument { SessionCommands("  ", rpc) }
        expectIllegalArgument { PromptImage.fromBytes(byteArrayOf(), "image/png") }
        expectIllegalArgument { PromptImage("image/svg+xml", "AQID") }
        expectIllegalArgument { PromptImage("image/png", "  ") }
        expectIllegalArgument { PromptImage("image/png", "AQID", name = " ") }

        val commands = SessionCommands("sess-main", rpc)
        expectIllegalArgumentSuspend { commands.prompt("   ") }
        expectIllegalArgumentSuspend { commands.prompt("\uFEFF\u0085") }
        expectIllegalArgumentSuspend { commands.prompt("hi", requestId = " ") }
        expectIllegalArgumentSuspend { commands.prompt("hi", timeZone = "") }
        expectIllegalArgumentSuspend { commands.prompt("hi", fileReceiptIds = listOf(" ")) }
        expectIllegalArgumentSuspend { commands.fork(atSeq = -1) }
        expectIllegalArgumentSuspend { commands.forkAt(atSeq = -1) }
        expectIllegalArgumentSuspend { commands.editQueueItem(" ", "text") }
        expectIllegalArgumentSuspend { commands.editQueueItem("q1", "  ") }
        expectIllegalArgumentSuspend { commands.removeQueueItem("") }
        expectIllegalArgumentSuspend { commands.steerQueueItem(" ") }
        assertTrue(rpc.calls.isEmpty())
    }

    @Test
    fun forkRejectsBlankOrSelfChildSessionId() = runBlocking {
        for (bad in listOf<JsonElement?>(
            null,
            buildJsonObject { put("sessionId", "") },
            buildJsonObject { put("sessionId", "sess-main") },
        )) {
            val rpc = FakeRpc { _, _ -> bad }
            val commands = SessionCommands("sess-main", rpc)
            try {
                commands.forkAt(5, sourceTitle = "Title")
                fail("Expected DshProtocolException for $bad")
            } catch (_: DshProtocolException) {
                // expected
            }
            assertEquals(listOf("session/fork"), rpc.endpoints)
        }
    }

    @Test
    fun forkAtDropsInheritedQueueInOrderAndBumpsTitle() = runBlocking {
        val rpc = FakeRpc { endpoint, args ->
            when (endpoint) {
                "session/fork" -> buildJsonObject { put("sessionId", "child") }
                "session/projections" -> projectionsResponse(
                    title = "测试标题",
                    nextStep = listOf(buildJsonObject { put("id", "s1") }),
                    nextTurn = listOf(buildJsonObject { put("id", "t1") }),
                )
                "session/updateQueue" -> buildJsonObject { put("accepted", true) }
                "session/rename" -> {
                    val req = args["request"] as JsonObject
                    buildJsonObject { put("title", req["title"]!!) }
                }
                else -> error("Unexpected endpoint $endpoint")
            }
        }
        val outcome = SessionCommands("src", rpc).forkAt(13, sourceTitle = "我改过的标题")
        assertEquals(ForkOutcome("child", title = "我改过的标题 (1)", leftQueued = 0, queueStateUnknown = false), outcome)
        assertEquals(
            listOf("session/fork", "session/projections", "session/updateQueue", "session/updateQueue", "session/rename"),
            rpc.endpoints,
        )
        assertEquals(
            buildJsonObject { putJsonObject("request") { put("sessionId", "src"); put("atSeq", 13) } },
            rpc.calls[0].args,
        )
        assertEquals("s1", ((rpc.calls[2].args["request"] as JsonObject)["itemId"] as JsonPrimitive).content)
        assertEquals("t1", ((rpc.calls[3].args["request"] as JsonObject)["itemId"] as JsonPrimitive).content)
        assertEquals("child", ((rpc.calls[2].args["request"] as JsonObject)["sessionId"] as JsonPrimitive).content)
        assertEquals("我改过的标题 (1)", ((rpc.calls[4].args["request"] as JsonObject)["title"] as JsonPrimitive).content)
    }

    @Test
    fun forkAtReportsUnknownQueueAndCleanupFailuresWithoutThrowing() = runBlocking {
        val unknownRpc = FakeRpc { endpoint, _ ->
            when (endpoint) {
                "session/fork" -> buildJsonObject { put("sessionId", "child") }
                "session/projections" -> throw DshRemoteException("gateway/internal", "boom")
                else -> error("Unexpected endpoint $endpoint")
            }
        }
        val unknownOutcome = SessionCommands("src", unknownRpc).forkAt(13)
        assertEquals(ForkOutcome("child", title = null, leftQueued = 0, queueStateUnknown = true), unknownOutcome)

        val partialRpc = FakeRpc { endpoint, args ->
            when (endpoint) {
                "session/fork" -> buildJsonObject { put("sessionId", "child") }
                "session/projections" -> projectionsResponse(
                    title = "T",
                    nextTurn = listOf(
                        buildJsonObject { put("id", "gone") },
                        buildJsonObject { put("id", "stuck") },
                        buildJsonObject { put("text", "missing-id") },
                    ),
                )
                "session/updateQueue" -> {
                    val itemId = ((args["request"] as JsonObject)["itemId"] as JsonPrimitive).content
                    if (itemId == "gone") throw DshRemoteException("session/queue-item-not-found", "gone")
                    throw DshRemoteException("gateway/internal", "stuck")
                }
                "session/rename" -> throw DshRemoteException("session/title-invalid", "bad")
                else -> error("Unexpected endpoint $endpoint")
            }
        }
        val partialOutcome = SessionCommands("src", partialRpc).forkAt(13)
        assertEquals(ForkOutcome("child", title = null, leftQueued = 2, queueStateUnknown = false), partialOutcome)
    }

    @Test
    fun forkAtRethrowsCoroutineCancellation() = runBlocking {
        val rpc = FakeRpc { endpoint, _ ->
            when (endpoint) {
                "session/fork" -> buildJsonObject { put("sessionId", "child") }
                "session/projections" -> throw CancellationException("cancelled")
                else -> error("Unexpected endpoint $endpoint")
            }
        }
        try {
            SessionCommands("src", rpc).forkAt(13)
            fail("Expected CancellationException")
        } catch (_: CancellationException) {
            // expected
        }
    }

    @Test fun rc2BranchIncludesTheWholeTurnAndNeverRetargetsARejectedFork(): Unit = runBlocking {
        fun tail(seq: Int, type: String) = logEvent(seq, type, JSONObject().put("turn", 1).put("step", 2))
        val events = listOf(
            replyEvent(1, "text"), replyEvent(2, "", toolCall = true),
            tail(3, "tool/call"), tail(4, "tool/result"), tail(5, "llm/retry"),
        )
        val rpc = FakeRpc { _, _ -> throw DshRemoteException("session/forbidden", "denied") }
        val commands = SessionCommands("src", rpc)
        assertNull(commands.forkAfterReply(events, 1))
        assertNull(commands.forkAfterReply(events + turnEndEvent(6, "interrupted"), 1))
        assertNull(commands.forkAfterReply(events + turnEndEvent(6, "completed"), 2))
        assertNull(commands.forkAfterReply(events + replyEvent(6, "later") + turnEndEvent(7, "completed"), 1))
        assertTrue(rpc.calls.isEmpty())

        val closed = events + turnEndEvent(6, "error")
        assertEquals(6, SessionCommands.forkPointAfterReply(closed, 1))
        assertTrue(runCatching { commands.forkAfterReply(closed, 1) }.exceptionOrNull() is DshRemoteException)
        assertEquals(listOf("session/fork"), rpc.endpoints)
        assertEquals(buildJsonObject {
            putJsonObject("request") { put("sessionId", "src"); put("atSeq", 6) }
        }, rpc.calls.single().args)
    }

    @Test
    fun forkPointsRequireContiguousEventsAndKeepThePromptEditBoundary() = runBlocking {
        val events = twoTurns()
        assertEquals(13, SessionCommands.forkPointAfterReply(events, 11))
        assertNull(SessionCommands.forkPointAfterReply(events.filter { it.seq != 12 }, 11))
        assertNull(SessionCommands.forkPointAfterReply(listOf(
            replyEvent(1, "reply"), turnEndEvent(2, "completed", turn = 2),
        ), 1))
        assertEquals(22, SessionCommands.forkPointAfterReply(events, 20))
        assertEquals(14, SessionCommands.forkPointBeforePrompt(events, 19))
        assertEquals(2, SessionCommands.forkPointBeforePrompt(events, 8))
        assertNull(SessionCommands.forkPointBeforePrompt(events.filter { it.seq != 17 }, 19))
        assertNull(
            SessionCommands.forkPointAfterReply(
                listOf(replyEvent(1, "text"), logEvent(2, "llm/retry"), turnEndEvent(3, "completed")),
                1,
            ),
        )
        assertEquals(2, SessionCommands.forkPointAfterReply(
            listOf(replyEvent(1, "text"), turnEndEvent(2, "error")), 1,
        ))
        assertNull(SessionCommands.forkPointAfterReply(
            listOf(replyEvent(1, "text"), turnEndEvent(2, "interrupted")), 1,
        ))
        assertEquals("修复登录 (1)", SessionCommands.bumpedForkTitle("修复登录"))
        assertEquals("修复登录 (2)", SessionCommands.bumpedForkTitle("修复登录 (1)"))
        assertEquals("修复登录（10）", SessionCommands.bumpedForkTitle("修复登录（9）"))
        assertEquals("v(100000000000000000000)", SessionCommands.bumpedForkTitle("v(99999999999999999999)"))

        val rpc = FakeRpc { endpoint, args ->
            when (endpoint) {
                "session/fork" -> buildJsonObject { put("sessionId", "child") }
                "session/projections" -> projectionsResponse(title = null)
                "session/rename" -> buildJsonObject { put("title", ((args["request"] as JsonObject)["title"]!!)) }
                else -> JsonNull
            }
        }
        val commands = SessionCommands("src", rpc)
        assertNull(commands.forkBeforePrompt(events.filter { it.seq >= 16 }, 19))
        assertTrue(rpc.calls.isEmpty())

        val editFork = commands.forkBeforePrompt(events, 19, sourceTitle = "当前标题")
        assertEquals(ForkOutcome("child", title = "当前标题", leftQueued = 0, queueStateUnknown = false), editFork)
        assertEquals(14, ((rpc.calls[0].args["request"] as JsonObject)["atSeq"] as JsonPrimitive).content.toInt())
        assertEquals("当前标题", ((rpc.calls[2].args["request"] as JsonObject)["title"] as JsonPrimitive).content)
    }

    private fun expectIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    private suspend fun expectIllegalArgumentSuspend(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}

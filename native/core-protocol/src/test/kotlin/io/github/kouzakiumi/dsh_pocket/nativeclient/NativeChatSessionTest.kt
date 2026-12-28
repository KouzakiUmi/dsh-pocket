package io.github.kouzakiumi.dsh_pocket.nativeclient

import io.github.kouzakiumi.dsh_pocket.core.protocol.HostOutcome
import io.github.kouzakiumi.dsh_pocket.core.protocol.RetiredSessionOperation
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class NativeChatSessionTest {
    @Test(timeout = 15_000) fun modelCatalogRefreshesOnlyForHostReadyAndRouteChanges(): Unit = runBlocking {
        MockWebServer().use { server ->
            val peer = SessionPeer(server)
            NativeChatSession("s", server.url("/").toString(), "test=fixture") { true }.use { chat ->
                peer.ready()
                peer.follow("s")
                val host = peer.receivedFrames.first().getString("streamId")
                fun emit(name: String, arg: String) = peer.item(host, JSONObject()
                    .put("type", "emit").put("event", name).put("args", JSONArray().put(arg)))
                emit("settings/document-updated", "appearance")
                emit("credentials/reference-updated", "key")
                emit("settings/document-updated", "llm-pi-ai")
                emit("llm/adapters-updated", "adapter")
                emit("llm/models-updated", "provider")
                emit("credentials/record-updated", "account")
                emit("auxiliary-model/changed", "task")
                emit("settings/document-updated", "agent-default-model")
                // A later host event is the barrier, even if extra revisions were published.
                peer.item(host, JSONObject().put("type", "emit").put("event", "api-session/status")
                    .put("args", JSONArray().put("other").put(true)))
                awaitCondition { chat.hostWork.value.hasWork(emptyList(), "s") }
                assertEquals(8L, chat.modelCatalogRevision.value)
            }
        }
    }

    @Test fun drawerAttentionBelongsToOneLoginAndFoldsSettledChildrenIntoTheirParent() {
        fun ask(id: String, plan: Boolean = false) = UserQuestionRequestedEvent(UserQuestionRequest(
            id, "child", listOf(UserQuestion("q", "hidden",
                intent = if (plan) JSONObject().put("kind", "plan-review") else null))))
        val rows = listOf(io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary(
            "child", java.time.Instant.EPOCH, running = true, blank = false, agentAvailable = true,
            origin = "subagent", parentSessionId = "main"))
        val asking = HostWork().accept(ask("a"), 100)
        assertEquals(1L, asking.nextAttentionDelay(899))
        assertTrue(asking.attention(rows, 899).isEmpty())
        assertEquals(mapOf("main" to DrawerAttention.Question), asking.attention(rows, 900))
        val combined = asking.accept(ask("p", true), 120)
            .accept(ApprovalRequestedEvent(ApprovalRequest("r", "main", "read")), 250)
        assertEquals(DrawerAttention.Plan, combined.attention(rows, 1000)["main"])
        assertEquals(DrawerAttention.Approval, combined.attention(rows, 1050)["main"])
        assertEquals(DrawerAttention.Plan, combined.attention(rows, 1050, "main", emptySet())["main"])
        val canceled = combined.accept(HostRequestCancelledEvent("r")).accept(HostRequestCancelledEvent("p"))
        assertEquals(DrawerAttention.Question, canceled.attention(rows, 2000)["main"])
        assertTrue(canceled.accept(UnknownHostEvent("api-session/removed",
            JSONObject().put("args", JSONArray().put("child")))).attention(rows, 2000).isEmpty())
        assertTrue(combined.accept(HostReadyEvent("next", "/")).attention(rows, 2000).isEmpty())
        assertTrue(combined.accept(null).accept(ask("a"), 10).attention(rows, 2000).isEmpty())
    }

    @Test fun workFollowsOtherSessionsWithoutLettingALateSnapshotOrOldLoginReviveThem() {
        fun row(id: String) = io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary(
            id, java.time.Instant.EPOCH, running = true, blank = false, agentAvailable = true)
        val stale = listOf(row("chat"), row("other"))
        val initial = HostWork()
        assertTrue(initial.hasWork(stale, "chat"))
        val stopped = initial.accept(SessionStatusEvent("other", false))
        assertFalse(stopped.hasWork(stale, "chat"))
        val child = stopped.accept(SessionStatusEvent("child", true))
        assertTrue(child.hasWork(stale, "chat"))
        val removed = child.accept(UnknownHostEvent("api-session/removed",
            JSONObject().put("args", JSONArray().put("child"))))
        assertFalse(removed.hasWork(stale, "chat"))
        val lost = child.accept(null)
        assertFalse(lost.accept(SessionStatusEvent("late", true)).hasWork(stale, "chat"))
        assertFalse(lost.accept(HostReadyEvent("new", "")).hasWork(emptyList(), "chat"))
        assertTrue(initial.hasWork(stale, "chat"))
    }

    @Test fun artifactHistoryRetainsTurnStartsAndRebuildsOnReplacementWithoutChangingEarlierFrames() {
        val transcript = ChatTranscript()
        fun append(seq: Int, type: String, data: String) {
            transcript.apply(SessionLogEvent.fromJson(JSONObject()
                .put("seq", seq).put("time", 1).put("type", type).put("data", JSONObject(data).put("turn", 1))))
        }
        assertNull(transcript.artifactLog)
        append(1, "turn/start", "{}")
        val start = checkNotNull(transcript.artifactLog)
        append(2, "tool/call", """{"name":"write","callId":"id","arguments":"{}"}""")
        append(3, "tool/result", """{"message":{"role":"tool","toolCallId":"id","isError":true}}""")
        append(4, "turn/end", """{"reason":{"kind":"completed"}}""")
        val failed = checkNotNull(transcript.artifactLog)
        assertEquals(0, start.receivedThrough)
        assertEquals(1, failed.receivedThrough)
        assertEquals(4, SessionArtifactLog(failed, TurnStartedEvent(5, 1L, JSONObject(), 5)).receivedThrough)
        assertEquals(listOf(SessionArtifactInput.Start(1)), start.inputs())
        assertEquals(3, failed.inputs().size)
        assertEquals(SessionArtifactInput.End(1, 4), failed.inputs().last())
        append(3, "tool/result", """{"message":{"role":"tool","toolCallId":"id","isError":false},
            "meta":{"operation":"create","path":"/work/report.pdf"}}""")
        val updated = checkNotNull(transcript.artifactLog).inputs()
        assertEquals(4, updated.size)
        assertEquals("write", (updated[1] as SessionArtifactInput.Call).name)
        assertEquals("/work/report.pdf", (updated[2] as SessionArtifactInput.Result).path)
        assertEquals(3, failed.inputs().size)
    }

    private fun message(seq: Int, text: String) = JSONObject().put("event", JSONObject()
        .put("type", "user/message").put("seq", seq).put("time", 5L)
        .put("data", JSONObject().put("role", "user").put("source", JSONObject().put("kind", "user"))
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)))))

    @Test(timeout = 30_000) fun typedHistoryPreservesOversizeMessagesAndRetiresActionsInBackground() = runBlocking {
        MockWebServer().use { server ->
            val peer = SessionPeer(server)
            NativeChatSession("s", server.url("/").toString(), "test=fixture") { true }.use { chat ->
                peer.ready()
                val follow = peer.follow("s")
                val text = "界".repeat(66_000)
                fun queued(id: String) = message(0, id).getJSONObject("event").getJSONObject("data").put("id", id)
                val file = queued("file")
                file.getJSONArray("content").put(JSONObject().put("type", "file"))
                val inbox = JSONObject().put("next-step", JSONArray().put(queued("steer")))
                    .put("next-turn", JSONArray().put(file)
                        .put(queued("auto").put("source", JSONObject().put("kind", "goal")))
                        .put(queued("job").put("source", JSONObject().put("kind", "tool-jobs")
                            .put("rpcId", "job-rpc").put("form", "notice")))
                        .put(queued("done").put("source", JSONObject().put("kind", "tool-jobs")))
                        .put(queued("invalid").put("role", "system").put("source", JSONObject().put("kind", "tool-jobs")))
                        .put(queued("system").put("role", "system")))
                val delivery = JSONObject().put("event", JSONObject().put("type", "deliverables/presented")
                    .put("seq", 3).put("time", 6L).put("data", JSONObject().put("turn", 1).put("callId", "present")
                        .put("files", JSONArray().put(JSONObject().put("path", "/work/result.pdf")))))
                val header = JSONObject().put("id", "s").put("cwd", "/work")
                peer.item(follow, JSONObject().put("type", "snapshot").put("header", header)
                    .put("projections", JSONObject().put("values", JSONObject().put("inbox", inbox)))
                    .put("cursor", 3).put("hasMore", true).put("records", JSONArray().put(message(2, text)).put(delivery)))
                val first = withTimeout(5_000) { chat.state.first { it.phase == NativeChatFrame.Phase.READY } }
                assertEquals(text, (first.items.single() as UserChatItem).text)
                assertEquals(listOf("steer" to true, "file" to false), first.inbox.map { it.id to it.canEditText })
                assertEquals(listOf(NativeBackgroundTask("job", "job-rpc", "notice", "job"),
                    NativeBackgroundTask("done", null, null, "done")), first.backgroundTasks)
                assertTrue(first.unavailable(NativeChatFrame.Phase.RECONNECTING).backgroundTasks.isEmpty())
                val actions = checkNotNull(first.actions)
                assertEquals("/api/remote.mux", server.takeRequest(5, TimeUnit.SECONDS)?.path)
                val page = async(start = CoroutineStart.UNDISPATCHED) { chat.loadEarlier(actions, 2) }
                val request = withContext(Dispatchers.IO) { checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
                assertEquals("/api/session/events", request.path)
                val id = JSONObject(request.body.readUtf8()).getString("rpcId")
                val value = JSONObject().put("records", JSONArray().put(message(1, "earlier"))).put("hasMore", false)
                server.enqueue(MockResponse().setBody(JSONObject().put("type", "server-response").put("rpcId", id)
                    .put("result", JSONObject().put("ok", true).put("value", value)).toString()))
                assertTrue(page.await())
                assertEquals(listOf("u1", "u2"), chat.state.value.items.map { it.key })
                assertEquals(1, first.items.size)
                assertFalse(chat.state.value.hasMore)
                chat.foreground(false)
                assertNull(chat.state.value.actions)
                assertTrue(chat.state.value.inbox.isEmpty())
                assertTrue(chat.state.value.backgroundTasks.isEmpty())
                assertEquals("/work", chat.state.value.cwd)
                assertEquals(listOf("/work/result.pdf"), chat.state.value.presentedFiles)
                val paused = chat.state.value
                val declaration = checkNotNull(paused.artifactLog).inputs().single() as SessionArtifactInput.Presented
                assertEquals(1, declaration.turn)
                assertEquals("/work/result.pdf", declaration.files.single().path)
                assertNull(paused.unavailable(NativeChatFrame.Phase.REFUSED).artifactLog)
                assertNull(paused.unavailable(NativeChatFrame.Phase.CLOSED).artifactLog)
                assertTrue(runCatching { actions.commands.cancel() }.exceptionOrNull() is RetiredSessionOperation)
                assertEquals(2, server.requestCount)
            }
        }
    }

    @Test(timeout = 30_000) fun loginRefusalOnAnOpenSocketRetiresPromptsApprovalsAndUploadsWithoutReplay() = runBlocking {
        for ((path, status) in listOf("/api/session/prompt" to 401, "/api/\$events/result" to 403,
            "/api/session/uploadFileBinary" to 401)) {
            MockWebServer().use { server ->
                val peer = SessionPeer(server)
                NativeChatSession("s", server.url("/").toString(), "test=fixture") { true }.use { chat ->
                    val events = peer.next().getString("streamId")
                    peer.item(events, JSONObject().put("type", "ready").put("clientId", "one"))
                    val follow = peer.follow("s")
                    peer.item(events, JSONObject().put("type", "waterfall").put("eventId", "approval")
                        .put("agentId", "s").put("event", "approval/request")
                        .put("request", JSONObject().put("toolName", "bash")))
                    peer.item(follow, JSONObject().put("type", "snapshot").put("cursor", 0)
                        .put("records", JSONArray()).put("header", JSONObject().put("id", "s")))
                    val actions = checkNotNull(withTimeout(5_000) { chat.state.first { it.actions != null } }.actions)
                    val ticket = actions.pending.value.single()
                    server.enqueue(MockResponse().setResponseCode(status))
                    val rejected = runCatching {
                        when (path) {
                            "/api/session/prompt" -> actions.commands.prompt("send")
                            "/api/session/uploadFileBinary" -> actions.commands.stageFile("test.txt", byteArrayOf(1))
                            else -> actions.respond(ticket, HostOutcome.AllowOnce)
                        }
                    }
                    assertTrue(rejected.isFailure)
                    withTimeout(5_000) { chat.state.first { it.phase == NativeChatFrame.Phase.SIGN_IN_REQUIRED } }
                    assertTrue(actions.pending.value.isEmpty())
                    assertNull(chat.state.value.actions)
                    chat.foreground(false)
                    chat.foreground(true)
                    assertEquals(NativeChatFrame.Phase.SIGN_IN_REQUIRED, chat.state.value.phase)
                    assertTrue(runCatching { actions.commands.prompt("old login") }.exceptionOrNull() is RetiredSessionOperation)
                    assertEquals("/api/remote.mux", server.takeRequest(5, TimeUnit.SECONDS)?.path)
                    assertEquals(path, server.takeRequest(5, TimeUnit.SECONDS)?.path?.substringBefore('?'))
                    assertEquals(2, server.requestCount)
                }
            }
        }
    }

    @Test(timeout = 30_000) fun resumeRequiresFreshSnapshotAndRejectsOldApprovalWithReusedId() = runBlocking {
        MockWebServer().use { server ->
            val first = SessionPeer(server)
            NativeChatSession("s", server.url("/").toString(), "test=fixture") { true }.use { chat ->
                suspend fun deliver(peer: SessionPeer, client: String): NativeChatFrame {
                    val events = peer.next().getString("streamId")
                    peer.item(events, JSONObject().put("type", "ready").put("clientId", client))
                    val follow = peer.follow("s")
                    peer.item(events, JSONObject().put("type", "waterfall").put("eventId", "shared")
                        .put("agentId", "s").put("event", "approval/request")
                        .put("request", JSONObject().put("toolName", "bash")))
                    assertNull(chat.state.value.actions)
                    peer.item(follow, JSONObject().put("type", "snapshot").put("cursor", 0)
                        .put("records", JSONArray()).put("header", JSONObject().put("id", "s")))
                    return withTimeout(5_000) { chat.state.first { it.actions != null } }
                }

                val old = checkNotNull(deliver(first, "old").actions)
                val ticket = old.pending.value.single()
                chat.foreground(false)
                chat.foreground(false)
                assertEquals(NativeChatFrame.Phase.PAUSED, chat.state.value.phase)
                assertTrue(old.pending.value.isEmpty())
                val next = SessionPeer(server)
                chat.foreground(true)
                chat.foreground(true)
                val current = checkNotNull(deliver(next, "new").actions)
                assertNotSame(old, current)
                assertNotSame(ticket, current.pending.value.single())
                assertTrue(runCatching { current.respond(ticket, HostOutcome.AllowOnce) }
                    .exceptionOrNull() is RetiredSessionOperation)
                assertEquals(2, server.requestCount)
                assertEquals(1, next.receivedFrames.count { it.optString("endpoint") == "session/follow" })
            }
        }
    }

    private suspend fun awaitCondition(condition: () -> Boolean) = withTimeout(5_000) {
        while (!condition()) delay(10)
    }

    private class PeerSocket : okhttp3.WebSocketListener() {
        private val opens = CopyOnWriteArrayList<JSONObject>()
        @Volatile private var socket: okhttp3.WebSocket? = null

        override fun onOpen(webSocket: okhttp3.WebSocket, response: okhttp3.Response) {
            socket = webSocket
        }

        override fun onMessage(webSocket: okhttp3.WebSocket, text: String) {
            val frame = JSONObject(text)
            if (frame.optString("type") == "open") opens.add(frame)
        }

        fun openFrame(endpoint: String): JSONObject {
            val deadline = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < deadline) {
                opens.firstOrNull { it.getString("endpoint") == endpoint }?.let { return it }
                Thread.sleep(10)
            }
            error("missing client open frame for $endpoint")
        }

        fun send(streamId: String, value: JSONObject) {
            check(socket?.send(JSONObject().put("type", "item").put("streamId", streamId).put("value", value).toString()) == true)
        }
    }

    private fun openedOwnerBinding(chat: NativeChatSession): Int? {
        val ownerField = NativeChatSession::class.java.getDeclaredField("owner").apply { isAccessible = true }
        val owner = ownerField.get(chat)
        val bindingField = SessionOwner::class.java.getDeclaredField("binding").apply { isAccessible = true }
        return bindingField.get(owner) as? Int
    }

    @Test(timeout = 30_000) fun sameUrlCloseAndNewBindingRetireOldPendingWatchAndLatePromptReply() = runBlocking {
        assertTrue(runCatching { NativeChatSession("s", "http://127.0.0.1:1/", "c=1", binding = 0) { true } }
            .exceptionOrNull() is IllegalArgumentException)
        MockWebServer().use { server ->
            // Separate queues for mux upgrades and unary RPCs so the in-flight old prompt never
            // steals the next WS upgrade response and its late 200 arrives after close + new open.
            val upgrades = java.util.concurrent.LinkedBlockingQueue<PeerSocket>()
            val unary = java.util.concurrent.LinkedBlockingQueue<MockResponse>()
            val promptRequests = java.util.concurrent.atomic.AtomicInteger()
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse =
                    if (request.path.orEmpty().endsWith("/api/remote.mux")) {
                        MockResponse().withWebSocketUpgrade(checkNotNull(upgrades.poll(5, TimeUnit.SECONDS)))
                    } else {
                        if (request.path.orEmpty().endsWith("/api/session/prompt")) promptRequests.incrementAndGet()
                        unary.poll(5, TimeUnit.SECONDS) ?: error("missing unary response")
                    }
            }

            fun newPeer(): PeerSocket = PeerSocket().also { upgrades.offer(it) }

            val peer1 = newPeer()
            val chat1 = NativeChatSession("s", server.url("/").toString(), "cookie=old", binding = 4) { it == "s" }
            var chat2: NativeChatSession? = null
            try {
                val ws1 = withContext(Dispatchers.IO) { checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
                assertEquals("cookie=old", ws1.getHeader("Cookie"))
                val eventsId1 = peer1.openFrame("\$events").getString("streamId")
                peer1.send(eventsId1, JSONObject().put("type", "ready").put("clientId", "client-1"))
                val followId1 = peer1.openFrame("session/follow").getString("streamId")
                peer1.send(followId1, JSONObject().put("type", "snapshot").put("header", JSONObject().put("id", "s"))
                    .put("cursor", 1).put("records", JSONArray().put(message(1, "hello"))))
                val first = withTimeout(5_000) { chat1.state.first { it.phase == NativeChatFrame.Phase.READY && it.actions != null } }
                val oldActions = checkNotNull(first.actions)
                // Real SessionOwner field proves owner.open received the constructor binding (not hardcoded 1).
                assertEquals(4, openedOwnerBinding(chat1))

                val questionBody = JSONObject()
                    .put("questions", JSONArray().put(JSONObject().put("id", "q1").put("question", "Pick")
                        .put("options", JSONArray().put(JSONObject().put("label", "Yes")))))
                    .put("timeout", JSONObject().put("id", "to-old"))
                peer1.send(eventsId1, JSONObject().put("type", "waterfall").put("eventId", "ev-old")
                    .put("agentId", "s").put("event", "user-questions/request").put("request", questionBody))
                val oldTicket = withTimeout(5_000) {
                    oldActions.pending.first { list -> list.any { it.eventId == "ev-old" } }.single { it.eventId == "ev-old" }
                }
                val seen = CopyOnWriteArrayList<String>()
                val listener = object : io.github.kouzakiumi.dsh_pocket.core.protocol.QuestionTimeoutListener {
                    override fun onRemaining(remainingMs: Long) { seen.add("ms:$remainingMs") }
                    override fun onHeld() { seen.add("held") }
                    override fun onEnd() { seen.add("end") }
                    override fun onError() { seen.add("error") }
                }
                checkNotNull(oldActions.watchQuestionTimeout(oldTicket, listener))
                val watchOpen = peer1.openFrame("userQuestions/watchTimeout")
                val watchStreamId = watchOpen.getString("streamId")
                assertEquals("to-old", watchOpen.getJSONObject("payload").getJSONObject("args").getString("id"))
                peer1.send(watchStreamId, JSONObject().put("remainingMs", 8_000))
                awaitCondition { "ms:8000" in seen }

                // Prompt stays blocked on the server while identity switches on the same URL via close + new.
                val late = async(start = CoroutineStart.UNDISPATCHED) {
                    runCatching { oldActions.commands.prompt("old", requestId = "req-old") }
                }
                val promptHttp = withContext(Dispatchers.IO) { checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
                assertEquals("/api/session/prompt", promptHttp.path)
                val rpcId = JSONObject(promptHttp.body.readUtf8()).getString("rpcId")

                chat1.close()
                assertEquals(NativeChatFrame.Phase.CLOSED, chat1.state.value.phase)
                assertNull(chat1.state.value.actions)
                assertTrue(oldActions.pending.value.isEmpty())
                assertNull(openedOwnerBinding(chat1))

                val peer2 = newPeer()
                val nextChat = NativeChatSession("s", server.url("/").toString(), "cookie=new", binding = 9) { it == "s" }
                chat2 = nextChat
                assertEquals(9, openedOwnerBinding(nextChat))
                val ws2 = withContext(Dispatchers.IO) { checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
                assertEquals("cookie=new", ws2.getHeader("Cookie"))
                val eventsId2 = peer2.openFrame("\$events").getString("streamId")
                peer2.send(eventsId2, JSONObject().put("type", "ready").put("clientId", "client-2"))
                val followId2 = peer2.openFrame("session/follow").getString("streamId")
                peer2.send(followId2, JSONObject().put("type", "snapshot").put("header", JSONObject().put("id", "s"))
                    .put("cursor", 1).put("records", JSONArray().put(message(1, "hello"))))
                val next = withTimeout(5_000) {
                    nextChat.state.first { it.phase == NativeChatFrame.Phase.READY && it.actions != null && it.actions !== oldActions }
                }
                val newActions = checkNotNull(next.actions)

                // Same eventId redelivered on the new socket creates a new ticket object; old ticket is unusable.
                peer2.send(eventsId2, JSONObject().put("type", "waterfall").put("eventId", "ev-old")
                    .put("agentId", "s").put("event", "user-questions/request").put("request", questionBody))
                val newTicket = withTimeout(5_000) {
                    newActions.pending.first { list -> list.any { it.eventId == "ev-old" } }.single { it.eventId == "ev-old" }
                }
                assertNotSame(oldTicket, newTicket)

                // Deliver the late 200 only after the new identity is live.
                unary.offer(MockResponse().setBody(JSONObject().put("type", "server-response").put("rpcId", rpcId)
                    .put("result", JSONObject().put("ok", true).put("value", JSONObject())).toString()))
                assertTrue(late.await().exceptionOrNull() is RetiredSessionOperation)
                assertEquals(1, promptRequests.get())

                assertTrue(oldActions.pending.value.isEmpty())
                assertEquals(listOf(newTicket), newActions.pending.value)
                assertTrue(runCatching { oldActions.commands.cancel() }.exceptionOrNull() is RetiredSessionOperation)
                assertTrue(runCatching { oldActions.watchQuestionTimeout(oldTicket, listener) }
                    .exceptionOrNull() is RetiredSessionOperation)
                assertNull(newActions.watchQuestionTimeout(oldTicket, listener))
                assertEquals(NativeChatFrame.Phase.READY, nextChat.state.value.phase)
                assertSame(newActions, nextChat.state.value.actions)
            } finally {
                chat2?.close()
                chat1.close()
            }
        }
    }

    @Test(timeout = 30_000) fun sessionOwnerSameBindingNewCookieIsIgnoredCounterexample() = runBlocking {
        // Counterexample: SessionOwner.open ignores a changed cookie under the same binding. Therefore
        // callers must never rely on a same-binding in-place cookie update; SessionBindings allocates a
        // fresh binding for a changed cookie and Conversation close/new rebuilds the holder.
        MockWebServer().use { server ->
            val peer = SessionPeer(server)
            val owner = SessionOwner.interactive({ true }, {})
            try {
                val life = owner.attach().lifetime
                owner.open(life, 7, server.url("/").toString(), null, "cookie=old", "s")
                peer.ready()
                val ws = withContext(Dispatchers.IO) { checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
                assertEquals("cookie=old", ws.getHeader("Cookie"))
                val connections = owner.stats()["connections"]
                assertEquals(SessionOwner.Opened(1, 2), owner.open(life, 7, server.url("/").toString(), null, "cookie=new", "s"))
                assertEquals(1, owner.stats()["connections"])
                assertEquals(connections, owner.stats()["connections"])
                assertEquals(1, server.requestCount)
            } finally {
                owner.close()
            }
        }
    }
}

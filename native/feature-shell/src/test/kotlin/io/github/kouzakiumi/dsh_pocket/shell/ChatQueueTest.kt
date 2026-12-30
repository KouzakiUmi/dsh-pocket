package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.ChatComposerAttachment
import io.github.kouzakiumi.dsh_pocket.chat.ChatDraftSubmission
import io.github.kouzakiumi.dsh_pocket.chat.ChatFileDraft
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.time.Duration
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.MockResponse
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatQueueTest {
    @Test fun phoneRouteReviewBindsTheExactAppAndOnlyQueuesOnce() = runBlocking {
        var live = true
        var revoked = 0
        var count = 0
        val app = RouteTarget("App", "org.example")
        val review = PhoneRouteReview("Summary", "revision", listOf(app), { live }, {}) {
            count++
            PreparedPhoneRoute("c".repeat(32), { live }) { revoked++ }
        }
        assertNull(review.confirm(RouteTarget(app.label, app.packageName), true) { true })
        assertNull(review.confirm(app, false) { true })
        assertNull(review.confirm(app, true) { false })
        assertEquals(0, count)
        val route = checkNotNull(review.confirm(app, true) { true })
        assertEquals(1, count)
        assertNull(review.confirm(app, true) { true })
        assertTrue(route.text(L10n.forTag("zh")).contains("mcp__phone__replay"))
        var prompts = 0
        assertTrue(route.queue({ true }) {
            route.discard()
            prompts++
        })
        assertFalse(route.queue({ true }) { prompts++ })
        route.discard()
        assertEquals(1, prompts)
        assertEquals(0, revoked)
        val stale = PhoneRouteReview("Changed", "rev", listOf(app), { live }, {}) {
            live = false
            PreparedPhoneRoute("d".repeat(32), { true }) { revoked++ }
        }
        assertNull(stale.confirm(app, true) { true })
        assertEquals(1, revoked)
    }

    @Test fun uncertainRouteIsRetiredWithoutSendingTwice() = runBlocking {
        var discarded = 0
        var calls = 0
        val route = PreparedPhoneRoute("a".repeat(32), { true }) { discarded++ }
        assertTrue(runCatching { route.queue({ true }) { calls++; throw java.io.IOException() } }.isFailure)
        assertFalse(route.queue({ true }) { calls++ })
        route.discard()
        assertEquals(1, discarded)
        assertEquals(1, calls)
    }

    private val refusal = DshRemoteException("rejected", "model", buildJsonObject {
        put("reason", "MODEL_DOES_NOT_SUPPORT_IMAGES")
    })

    private class Tunnel(override val workspaceFileConnection: WorkspaceFileConnection? = null) : WorkspaceFileUploadCarrier {
        override val kind = "remote-relay"
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no reader")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult = error("unexpected")
    }

    @Test fun textOnlyRefusalKeepsTheRequestAndStagesEachFileOnceAcrossAnUncertainReply(): Unit = runBlocking {
        val submitted = Attempt("prompt", listOf("pic", "doc"), "stable")
        val uploads = mutableListOf<String>()
        var calls = 0
        fun delivery() = ChatPromptDelivery(Tunnel(), "chat", submitted,
            listOf(ChatFileDraft("doc", "doc.txt", byteArrayOf(2))),
            listOf(PromptImage.fromBytes(byteArrayOf(1), "image/png", "x.png")),
            L10n.forTag("en"), { true }, { false }, { name, bytes ->
                uploads += name
                assertArrayEquals(if (name == "x.png") byteArrayOf(1) else byteArrayOf(2), bytes)
                name
            }) { text, images, receipts, id, mode ->
                assertEquals("stable", id)
                assertEquals("prompt", text)
                assertEquals(PromptMode.STEER, mode)
                if (++calls == 1) {
                    assertEquals(1, images.size)
                    assertEquals(listOf("doc.txt"), receipts)
                    throw refusal
                }
                assertTrue(images.isEmpty())
                assertEquals(listOf("doc.txt", "x.png"), receipts)
                if (calls == 2) throw DshTransportException("lost")
            }
        val first = delivery()
        first.prepare()
        assertTrue(runCatching { first.deliver(PromptMode.STEER, false) }.exceptionOrNull() is DshTransportException)
        assertEquals(2, calls)
        val retry = delivery()
        retry.prepare()
        assertTrue(retry.deliver(PromptMode.STEER, true))
        assertEquals(3, calls)
        assertEquals(listOf("doc.txt", "x.png"), uploads)
    }

    @Test fun unknownAcceptedOrRetiredPromptsNeverUploadOrResendAnImage(): Unit = runBlocking {
        for (state in listOf("timeout", "denied", "previous", "observed", "retired")) {
            var calls = 0
            val delivery = ChatPromptDelivery(Tunnel(), "chat", Attempt("", listOf("pic")), emptyList(),
                listOf(PromptImage.fromBytes(byteArrayOf(1), "image/png")), L10n.forTag("en"),
                { state != "retired" || calls == 0 }, { state == "observed" && calls > 0 },
                { _, _ -> error("must not upload") }) { _, _, _, _, _ ->
                calls++
                when (state) {
                    "timeout" -> throw DshTransportException("lost")
                    "denied" -> throw DshRemoteException("permission", "denied")
                    else -> throw refusal
                }
            }
            delivery.prepare()
            val failure = runCatching { delivery.deliver(PromptMode.QUEUE, state == "previous") }.exceptionOrNull()
            when (state) {
                "timeout" -> assertTrue(failure is DshTransportException)
                "observed" -> assertNull(failure)
                "retired" -> assertTrue(failure is RetiredSessionOperation)
                else -> assertTrue(failure is DshRemoteException)
            }
            assertEquals(1, calls)
        }
    }

    @Test fun onlyExplicitUploadAbsencePublishesAnAcknowledgedQuotedWorkspacePath(): Unit = runBlocking {
        val methods = mutableListOf<String>()
        val tunnel = Tunnel(object : WorkspaceFileConnection {
            override val capabilities = setOf("workspace.upload.v1")
            override suspend fun request(method: String, args: JsonObject, timeout: Duration): JsonElement {
                assertEquals(JsonPrimitive("chat"), args["sessionId"])
                methods += method
                return buildJsonObject {
                    put("uploadId", args.getValue("uploadId"))
                    when (method) {
                        "workspace.upload.open" -> put("chunkBytes", 4)
                        "workspace.upload.chunk" -> put("receivedBytes", 1)
                        "workspace.upload.commit" -> {
                            put("name", "a (2).txt")
                            put("path", "./a (2).txt")
                            put("bytes", 1)
                        }
                        else -> error("unexpected transfer")
                    }
                }
            }
        })
        val strings = L10n.forTag("en")
        var sent = 0
        val submitted = Attempt("read", listOf("doc"), "sent-workspace")
        fun delivery(error: Exception) = ChatPromptDelivery(tunnel, "chat", submitted,
            listOf(ChatFileDraft("doc", "a.txt", byteArrayOf(1))), emptyList(), strings, { true }, { false },
            { _, _ -> throw error }) { text, _, receipts, _, _ ->
                sent++
                assertTrue(receipts.isEmpty())
                assertEquals("read\n\n${strings.stateWorkspaceFilesHint}\n- \"./a (2).txt\"", text)
            }
        fun missing(remote: Boolean) = DshRemoteException("METHOD_NOT_ALLOWED", "missing", buildJsonObject {
            put("endpoint", "fileUploads/upload")
            put("remote", remote)
        })
        for (failure in listOf(missing(false), DshTransportException("lost"), DshHttpException(403, "denied"))) {
            // Coroutine stack-trace recovery may copy an exception with the original as cause.
            val thrown = runCatching { delivery(failure).prepare() }.exceptionOrNull()
            assertEquals(failure.javaClass, thrown?.javaClass)
            assertTrue(thrown === failure || thrown?.cause === failure)
        }
        assertTrue(methods.isEmpty())
        val direct = delivery(missing(true))
        direct.prepare()
        val shelf = ChatDraftShelf()
        val draft = ChatDraftSubmission("  read  ")
        assertFalse(direct.deliver(PromptMode.QUEUE, false) { rendered, count ->
            assertEquals(0, count)
            shelf.rememberUpload("chat", submitted, draft, null, rendered, count)
        })
        val source = queued("workspace", text = "read\n\n${strings.stateWorkspaceFilesHint}\n- \"./a (2).txt\"")
        val workspace = checkNotNull(shelf.upload("chat", source))
        assertEquals(draft, source.withdrawalDraft(null, workspace)?.draft)
        assertNull(shelf.upload("other", source))
        assertNull(shelf.upload("chat", queued("wrong", text = source.text)))
        assertNull(shelf.upload("chat", queued("workspace", text = source.text + " (edited)")))
        assertNull(shelf.upload("chat", queued("workspace", parts = listOf(TextPart(source.text),
            FilePart(FileAttachment(name = "new.pdf"))))))
        assertNull(ChatDraftShelf().upload("chat", source))
        assertFalse(source.canReissue(null, workspace))
        shelf.deliveredUploads("chat", listOf(UserChatItem(1, 0L, source.text, emptyList(), emptyList(),
            submitted.requestId)), emptyList())
        assertNull(shelf.upload("chat", source))
        assertEquals(1, sent)
        assertEquals(listOf("workspace.upload.open", "workspace.upload.chunk", "workspace.upload.commit"), methods)
    }

    @Test fun defaultSendSteersOnlyNewRunningPromptsAndNeverChangesARetry() {
        val active = Attempt("running", emptyList())
        assertEquals(PromptMode.STEER, active.modeForDispatch(null, running = true))
        assertEquals(PromptMode.STEER, active.modeForDispatch(null, running = false))
        assertNull(active.modeForDispatch(PromptMode.QUEUE, running = true))
        val idle = Attempt("idle", emptyList())
        assertEquals(PromptMode.QUEUE, idle.modeForDispatch(null, running = false))
        assertEquals(PromptMode.QUEUE, idle.modeForDispatch(null, running = true))
        val explicit = Attempt("wait", emptyList())
        assertEquals(PromptMode.QUEUE, explicit.modeForDispatch(PromptMode.QUEUE, running = true))
    }

    @Test fun interruptionOnlyContinuesOnTheSameRegistrationAndNeverConvertsAuthFailureToASteer() = runBlocking {
        var current = true
        var result: ChatStopResult? = null
        val idle = CompletableDeferred<Boolean>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            result = stopForDelivery({ current }, {}, { idle.await() })
        }
        assertNull(result)
        current = false
        idle.complete(true)
        job.join()
        assertTrue(job.isCancelled)
        assertNull(result)
        val expired = runCatching {
            stopForDelivery({ true }, { throw DshHttpException(401, "expired") }, { error("not accepted") })
        }
        assertTrue(expired.exceptionOrNull() is DshHttpException)
        val refused = stopForDelivery({ true }, { throw DshRemoteException("busy", "busy") }, { error("not accepted") })
        assertEquals(ChatStopResult.Refused, refused)
        assertEquals(ChatStopResult.TimedOut, stopForDelivery({ true }, {}, { false }))
        assertEquals(ChatStopResult.Idle, stopForDelivery({ true }, {}, { true }))
    }

    @Test fun reconnectRecoversOnlyTheSameLoginAndNeverReplaysAQueueAction() {
        MockWebServer().use { server ->
            repeat(6) { server.enqueue(MockResponse().setResponseCode(403)) }
            val url = server.url("/").toString()
            fun session(host: String) = Conversation("session", url, "cookie=a", host)
            val original = session("local")
            val row = QueueDelivery(queued("removed"), null)
            original.queuedRecovery = listOf(row)
            original.restoredQuote = "previous answer"
            original.movingQueue = true
            val saved = original.retryDraft()
            original.close()
            val next = session("local")
            val other = session("other")
            try {
                saved.restore(next)
                saved.restore(other)
                assertEquals(listOf(row), next.queuedRecovery)
                assertEquals("previous answer", next.restoredQuote)
                assertFalse(next.movingQueue)
                assertFalse(next.busy)
                assertTrue(other.queuedRecovery.isEmpty())
                assertNull(other.restoredQuote)
            } finally {
                next.close()
                other.close()
            }
        }
    }

    private fun queued(
        id: String, steer: Boolean = false, text: String = id, origin: String = "user",
        parts: List<Part> = listOf(TextPart(text)),
    ) = QueuedPrompt(Message(id, MessageRole.USER, parts, MessageSource(origin, JSONObject().put("rpcId", "sent-$id"))), steer)

    @Test fun onlyAdmissionRefusalsOfferOneTapPromptDelivery() {
        assertTrue(DshRemoteException("session/agent-busy", "busy").promptRefused())
        assertTrue(DshRemoteException("session/model-unavailable", "busy").promptRefused())
        assertFalse(DshRemoteException("session/steer-unavailable", "ended").promptRefused())
        assertFalse(DshRemoteException("session/attachment-invalid", "file").promptRefused())
        assertFalse(DshRemoteException("session/model-unavailable", "image", buildJsonObject {
            put("reason", "MODEL_DOES_NOT_SUPPORT_IMAGES")
        }).promptRefused())
        assertFalse(PromptStageFailure(DshRemoteException("session/agent-busy", "file")).promptRefused())
        assertFalse(DshRemoteException("gateway/internal", "unknown").promptRefused())
        assertFalse(DshTransportException("offline").promptRefused())
        assertFalse(DshProtocolException("partial").promptRefused())
        assertFalse(DshHttpException(408, "unknown").promptRefused())
    }

    @Test fun rejectionBindsToTheOriginalDraftRegistrationModelAndTurnEvenAfterTheAttemptWasReset() {
        val model = ModelSelection("upstream", "one")
        val destination = PromptDestination(Any(), 7, SessionModelDisplay(model), SessionModelSnapshot(3, model),
            model, null, true, 23L, null, 17, 4, 9)
        val files = listOf(ChatComposerAttachment("a", "same.txt"), ChatComposerAttachment("b", "same.txt"))
        val draft = ChatDraftSubmission("body", "quote", files)
        val sent = Attempt(withQuote("quote", "body"), files.map { it.id }, "sent-main")
        sent.modeForDispatch(PromptMode.STEER)
        sent.started(draft)
        sent.rejected()
        val rejected = RejectedPrompt(sent, PromptMode.STEER, destination, draft.text, draft.quote)
        fun matches(active: Attempt? = sent, context: PromptDestination = destination, saved: String = draft.text,
                    edited: String? = draft.text, quote: String? = draft.quote, tray: List<ChatComposerAttachment> = files) =
            rejected.draft(active, context, saved, edited, quote, tray)
        assertEquals(draft, matches())
        assertNull(matches(active = null))
        assertNull(matches(active = Attempt(sent.text, sent.attachments, sent.requestId)))
        assertNull(matches(saved = "changed"))
        assertNull(matches(edited = "changed"))
        assertNull(matches(edited = null))
        assertNull(matches(quote = null))
        assertNull(matches(quote = "another"))
        assertNull(matches(tray = files.reversed()))
        assertNull(matches(tray = files.drop(1)))
        listOf(destination.copy(registration = Any()), destination.copy(modelRevision = 8),
            destination.copy(model = SessionModelDisplay(null)), destination.copy(live = null),
            destination.copy(chosen = model.copy(provider = "different")), destination.copy(running = false),
            destination.copy(started = 24L), destination.copy(ended = 18), destination.copy(lastUser = 19),
            destination.copy(editorRevision = 5), destination.copy(draftVersion = 10)).forEach {
            assertNull(matches(context = it))
        }
        // A late echo still vetoes a retry after rejected() cleared the original submitted text.
        assertTrue(sent.hasReceipt(emptyList(), listOf(queued("main"))))
        assertFalse(sent.hasReceipt(emptyList(), listOf(queued("main", origin = "agent"))))
        val echo = UserChatItem(42, 1L, "body", emptyList(), emptyList(), sent.requestId)
        assertTrue(sent.hasReceipt(listOf(echo), emptyList()))
        assertFalse(sent.observed(listOf(echo), emptyList()))
    }

    @Test fun heldSendReconcilesOnlyTheOriginalDispatchAcrossReaderAndDraftChanges() {
        val drafts = SessionDrafts()
        val attempt = Attempt("same", emptyList(), "sent-main")
        val body = ChatDraftSubmission("same", quote = "previous")
        attempt.modeForDispatch(PromptMode.QUEUE)
        attempt.started(body)
        val held = HeldPrompt(body, null, attempt = attempt)
        assertTrue(drafts.shelf.add("main", held))
        drafts.save("main", "new", null, quote = "changed")
        assertEquals("changed", drafts.take("main")?.quote)
        assertTrue(drafts.hasText("main"))
        assertTrue(drafts.shelf["other"].isEmpty())
        assertTrue(SessionDrafts().shelf["main"].isEmpty())
        assertTrue(held.matches(body, null))
        assertFalse(held.matches(body.copy(quote = null), null))
        assertFalse(held.observed(emptyList(), listOf(queued("other", text = "same"))))
        assertFalse(held.observed(emptyList(), listOf(queued("main", origin = "tool-jobs"))))
        val sameBody = UserChatItem(1, 0L, "same", emptyList(), emptyList(), "another")
        assertFalse(held.observed(listOf(sameBody), emptyList()))
        assertTrue(held.observed(emptyList(), listOf(queued("main"))))
        assertTrue(held.observed(listOf(UserChatItem(1, 0L, "edited", emptyList(),
            emptyList(), attempt.requestId)), emptyList()))
        val newer = HeldPrompt(ChatDraftSubmission("new"), null)
        assertTrue(drafts.shelf.add("main", newer))
        drafts.shelf.remove("main", held)
        assertEquals(listOf(newer), drafts.shelf["main"])
        drafts.shelf.forget("main")
        assertFalse(drafts.hasText("main"))
    }

    @Test fun ambiguousWithdrawalKeepsTheOriginalAndNeverInfersSuccessFromAnEmptyInbox() {
        val source = queued("item", text = "<dsh-note>app</dsh-note>\n/hello")
        val held = checkNotNull(source.withdrawalDraft(null))
        assertTrue(held.imported)
        assertEquals("/hello", held.draft.text)
        assertFalse(held.observed(emptyList(), listOf(source)))
        assertFalse(held.observed(emptyList(), emptyList()))
        assertFalse(held.restorable(emptyList(), emptyList()))
        assertFalse(held.restorable(emptyList(), listOf(source)))
        assertFalse(held.observed(listOf(UserChatItem(1, 0, "/hello", emptyList(), emptyList(),
            "unrelated", messageId = "item")), emptyList()))
        assertTrue(held.uncertain)
        fun received(id: String, kind: String = "user") = UserChatItem(1, 0, "/hello", emptyList(), emptyList(), id, kind)
        val echo = received("sent-item")
        assertTrue(source.inTranscript(listOf(echo)))
        assertFalse(source.inTranscript(listOf(received("other"))))
        assertFalse(source.inTranscript(listOf(received("sent-item", "injected"))))
        assertTrue(held.observed(listOf(echo), emptyList()))
        held.removed()
        assertTrue(held.restorable(emptyList(), emptyList()))
        assertFalse(held.uncertain)
        assertFalse(held.observed(listOf(echo), emptyList()))
    }

    @Test fun acceptanceRequiresTheSameEditorOwnerQuoteAndAttachmentsEvenIfTheTextMatches() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403))
            val chat = Conversation("session", server.url("/").toString(), "cookie=a", "host", draft = "A")
            try {
                val draft = ChatDraftSubmission("A")
                fun start(): Attempt = Attempt("A", emptyList()).also {
                    it.started(draft)
                    chat.retry = it
                    assertTrue(chat.trackPrompt(draft, null, null, it))
                }
                val previous = start()
                val saved = HeldPrompt(draft, null)
                assertTrue(chat.shelf.add(chat.id, saved))
                chat.sendingPrompt = previous
                assertEquals(listOf(saved), chat.visibleHeldPrompts)
                chat.sendingPrompt = null
                assertEquals(2, chat.visibleHeldPrompts.size)
                chat.shelf.remove(chat.id, saved)
                assertSame(previous, chat.pendingPrompt(draft, null)?.attempt)
                chat.detachPending()
                chat.draft = "B"
                chat.draft = "A"
                assertNull(chat.pendingPrompt(draft, null))
                assertFalse(chat.acceptReceipt(previous, null))
                val quoted = start()
                chat.restoredQuote = "other"
                assertFalse(chat.acceptReceipt(quoted, null, fromFollow = true))
                assertEquals("other", chat.restoredQuote)
                chat.restoredQuote = null
                assertFalse(chat.acceptReceipt(start(), null, editorText = "newer"))
                val attached = Attempt("A", listOf("missing")).also { it.started(draft) }
                chat.retry = attached
                assertFalse(chat.acceptReceipt(attached, null))
                assertEquals("A", chat.draft)
                assertEquals(0, chat.clearToken)
                assertTrue(chat.acceptReceipt(start(), null))
                assertEquals("", chat.draft)
                assertEquals(1, chat.clearToken)
            } finally {
                chat.close()
            }
        }
    }

    @Test fun rejoinedEditorCannotRestoreAnAlreadyProvenPrompt() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403))
            val draft = ChatDraftSubmission("lost")
            val attempt = Attempt(draft.text, emptyList()).also { it.started(draft) }
            val chat = Conversation("session", server.url("/").toString(), "cookie=a", "host", draft.text, attempt)
            try {
                assertTrue(chat.trackPrompt(draft, null, null, attempt))
                val mounted = chat.draftVersion
                assertTrue(chat.acceptReceipt(attempt, null, fromFollow = true))
                assertFalse(chat.updateEditorDraft(mounted, draft.text))
                assertEquals("", chat.draft)
                assertNull(chat.retry)
                assertTrue(chat.heldPrompts.isEmpty())
                assertTrue(chat.updateEditorDraft(chat.draftVersion, "newer"))
                assertFalse(chat.updateEditorDraft(mounted, draft.text))
                assertEquals("newer", chat.draft)
            } finally {
                chat.close()
            }
        }
    }

    @Test fun confirmedWithdrawalAfterALostReplyRetainsOneCopyAndKeepsOtherSessionsSeparate() {
        val shelf = ChatDraftShelf()
        val source = queued("item")
        val abandoned = checkNotNull(source.withdrawalDraft(null))
        val confirmed = checkNotNull(source.withdrawalDraft(null))
        assertTrue(shelf.add("main", abandoned))
        assertTrue(shelf.add("main", confirmed))
        val other = QueueDelivery(queued("other"), null)
        shelf.recover("second", listOf(other))
        shelf.removed("main", confirmed)
        assertEquals(listOf(confirmed), shelf["main"])
        assertFalse(confirmed.uncertain)
        assertTrue(shelf.recovery("main").isEmpty())
        shelf.forget("main")
        assertSame(other, shelf.recovery("second").single())
    }

    @Test fun aFullShelfNeverSilentlyReplacesAnEarlierMessage() {
        val shelf = ChatDraftShelf()
        val oldest = HeldPrompt(ChatDraftSubmission("first"), null)
        assertTrue(shelf.add("first", oldest))
        repeat(29) { assertTrue(shelf.add("more", HeldPrompt(ChatDraftSubmission("text $it"), null))) }
        assertFalse(shelf.add("new", HeldPrompt(ChatDraftSubmission("new"), null)))
        assertSame(oldest, shelf["first"].single())
        shelf.remove("first", oldest)
        assertTrue(shelf.add("new", HeldPrompt(ChatDraftSubmission("new"), null)))
    }

    @Test fun resumePreservesRemoteAttachmentsAndCannotRunAfterRetirementOrAnIdleTimeout(): Unit = runBlocking {
        val remote = queued("remote", parts = listOf(FilePart(FileAttachment(name = "other.pdf"))))
        assertFalse(remote.canSendQueued(false, null))
        assertTrue(remote.canSendQueued(true, null))
        assertFalse(queued("auto", origin = "tool-jobs").canSendQueued(true, null))
        var active = true
        var waiting = true
        var running = true
        var writes = 0
        suspend fun attempt(stop: suspend () -> ChatStopResult) =
            resumeWaitingInbox({ active }, { waiting }, { running }, stop) { writes++ }
        assertFalse(attempt { ChatStopResult.TimedOut })
        attempt { active = false; ChatStopResult.Idle }
        active = true
        attempt { waiting = false; running = false; ChatStopResult.Idle }
        assertEquals(0, writes)
        waiting = true
        attempt { error("already idle") }
        assertEquals(1, writes)
    }

    @Test fun queueBehindAnInterjectionExcludesOtherInterjectionsAndMissingOriginals() {
        val first = queued("first", true)
        val rows = listOf(first, queued("second", true), queued("a"), queued("auto", origin = "tool-jobs"),
            queued("from-desktop", parts = listOf(FilePart(FileAttachment(name = "file.txt")))), queued("b"))
        val plan = queuePlan(rows, first, null)
        assertEquals(listOf("first", "a", "b"), plan.map { it.text })
        assertEquals(listOf(PromptMode.STEER, PromptMode.QUEUE, PromptMode.QUEUE), plan.map { it.mode })
        assertEquals(listOf("a", "b"), queuePlan(rows, rows[2], null).map { it.text })
        assertEquals(listOf("b"), queuePlan(rows, rows.last(), null).map { it.text })
        assertTrue(queuePlan(rows, rows[3], null).isEmpty())
        assertTrue(queuePlan(rows, rows[4], null).isEmpty())
        assertTrue(queuePlan(rows, queued("first", true), null).isEmpty())
        assertTrue(plan.all { it.attempt.requestId != it.source.requestId })
    }

    @Test fun cancelAcknowledgementAloneCannotStartTheTurnOrRemoveAnythingBehindIt() = runBlocking {
        val rows = listOf(queued("first"), queued("taken"), queued("third"))
        val idle = CompletableDeferred<Boolean>()
        val calls = mutableListOf<String>()
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            moveQueued(queuePlan(rows, rows.first(), null),
                takeOut = { calls += "remove ${it.text}"; it.text != "taken" },
                idle = { calls += "cancel"; idle.await() },
                deliver = { calls += "send ${it.text}" })
        }
        assertEquals(listOf("remove first", "cancel"), calls)
        idle.complete(true)
        task.join()
        assertEquals(listOf("remove first", "cancel", "remove taken", "remove third", "send first", "send third"), calls)
    }

    @Test fun timeoutOrMissingSelectedItemCannotDispatchAnything() = runBlocking {
        val rows = listOf(queued("first"), queued("second"))
        val plan = queuePlan(rows, rows.first(), null)
        moveQueued(plan, { false }, { error("must not stop") }, { error("must not send") })
        val removed = mutableListOf<String>()
        moveQueued(plan, { removed += it.text; true }, { false }, { error("must not send") })
        assertEquals(listOf("first"), removed)
    }

    @Test fun lostReplyKeepsOnlyTheReissuedIdForAnUnchangedManualRetry() {
        val row = QueueDelivery(queued("old", text = "<dsh-note>voice</dsh-note>\nhello"), null)
        assertEquals("hello", row.display)
        assertNotSame(row, row.retry("hello"))
        row.attempt.started(ChatDraftSubmission(row.text))
        assertSame(row, row.retry("hello"))
        val changed = row.retry("edited")!!
        assertNotEquals(row.attempt.requestId, changed.attempt.requestId)
        assertEquals("<dsh-note>voice</dsh-note>\nedited", changed.text)
        assertNull(changed.retry(" "))
        val echo = UserChatItem(10, 0, "hello", emptyList(), emptyList(), row.attempt.requestId)
        assertTrue(row.delivered(listOf(echo), emptyList()))
        assertFalse(changed.delivered(listOf(echo), emptyList()))
    }

    @Test fun onlyDroppedTransportOrAnOverflowAfterAttachmentDispatchIsUncertain() {
        assertTrue(uncertainDelivery(DshTransportException("offline"), false))
        assertTrue(uncertainDelivery(DshCarrierLostException("lost"), true))
        assertTrue(uncertainDelivery(DshProtocolException("truncated reply"), false))
        assertTrue(uncertainDelivery(DshHttpException(504, "timeout"), false))
        assertTrue(uncertainDelivery(DshClosedException(), false))
        val overflow = DshRemoteException("RESPONSE_TOO_LARGE", "large")
        assertTrue(uncertainDelivery(overflow, true))
        assertFalse(uncertainDelivery(overflow, false))
        assertFalse(uncertainDelivery(DshHttpException(401, "sign in"), true))
        assertFalse(uncertainDelivery(DshRemoteException("session/agent-busy", "busy"), true))
    }
}

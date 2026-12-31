package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveCommand
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveEdit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveSearch
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveTool
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveWebpage
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatApproveWrite
import io.github.kouzakiumi.dsh_pocket.core.protocol.ContinuedQuestion
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.core.protocol.QuestionAnswer
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import io.github.kouzakiumi.dsh_pocket.nativeclient.HostEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.QuestionOption
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestion
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequest
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatRequestStateTest {

    private fun sampleQuestionRequest(
        eventId: String = "ev-1",
        purpose: String? = null,
        questions: List<UserQuestion> = listOf(
            UserQuestion(
                id = "q1",
                question = "Pick one",
                options = listOf(QuestionOption("Alpha"), QuestionOption("Beta")),
                multiSelect = false,
            ),
            UserQuestion(
                id = "q2",
                question = "Pick many",
                options = listOf(QuestionOption("X"), QuestionOption("Y"), QuestionOption("Z")),
                multiSelect = true,
            ),
        ),
    ): UserQuestionRequest = UserQuestionRequest(
        eventId = eventId,
        sessionId = "s-main",
        questions = questions,
        raw = if (purpose == null) JSONObject() else JSONObject().put("purpose", purpose),
    )

    @Test
    fun singleAndMultiSelectToggleAndValidateThroughHostOutcome() {
        val req = sampleQuestionRequest()
        var drafts = ChatRequestLogic.initialDrafts(req)
        assertFalse(ChatRequestLogic.isComplete(req, drafts))
        assertNull(ChatRequestLogic.buildAnswers(req, drafts))

        // Single select replaces previous choice
        drafts = listOf(
            ChatRequestLogic.toggleOption(drafts[0], 0, multiSelect = false).let {
                ChatRequestLogic.toggleOption(it, 1, multiSelect = false)
            },
            drafts[1],
        )
        assertEquals(setOf(1), drafts[0].selected)
        assertFalse(ChatRequestLogic.isComplete(req, drafts))

        // Multi select toggles multiple choices and custom text
        var d2 = ChatRequestLogic.toggleOption(drafts[1], 0, multiSelect = true)
        d2 = ChatRequestLogic.toggleOption(d2, 2, multiSelect = true)
        d2 = ChatRequestLogic.updateCustomText(d2, "  extra detail  ")
        drafts = listOf(drafts[0], d2)

        assertTrue(ChatRequestLogic.isComplete(req, drafts))
        val outcome = ChatRequestLogic.buildAnswers(req, drafts)
        assertNotNull(outcome)
        assertEquals("ev-1", outcome!!.eventId)
        val answers = ((outcome.toJson()["value"] as JsonObject)["answers"] as JsonArray)
        assertEquals(2, answers.size)
        val a0 = answers[0] as JsonObject
        assertEquals(JsonPrimitive("q1"), a0["id"])
        assertEquals(JsonArray(listOf(JsonPrimitive("Beta"))), a0["selected"])
        assertNull(a0["custom"])
        val a1 = answers[1] as JsonObject
        assertEquals(JsonPrimitive("q2"), a1["id"])
        assertEquals(JsonArray(listOf(JsonPrimitive("X"), JsonPrimitive("Z"))), a1["selected"])
        assertEquals(JsonPrimitive("extra detail"), a1["custom"])
    }

    @Test
    fun scheduleAuthorizationDisablesCustomTextEvenWhenInjectedInDraft() {
        val req = sampleQuestionRequest(
            purpose = "schedule-authorization",
            questions = listOf(
                UserQuestion(
                    id = "dsh-go-schedule-authorization-1",
                    question = "Allow scheduled run?",
                    options = listOf(QuestionOption("Allow"), QuestionOption("Deny")),
                    multiSelect = false,
                ),
            ),
        )
        val customOnly = listOf(QuestionDraft(customOpen = true, customText = "Yes please"))
        assertFalse(ChatRequestLogic.isComplete(req, customOnly))
        assertNull(ChatRequestLogic.buildAnswers(req, customOnly))

        val selectedPlusCustom = listOf(QuestionDraft(selected = setOf(0), customOpen = true, customText = "notes"))
        assertTrue(ChatRequestLogic.isComplete(req, selectedPlusCustom))
        val outcome = ChatRequestLogic.buildAnswers(req, selectedPlusCustom)!!
        val answer = ((outcome.toJson()["value"] as JsonObject)["answers"] as JsonArray)[0] as JsonObject
        assertEquals(JsonArray(listOf(JsonPrimitive("Allow"))), answer["selected"])
        assertNull(answer["custom"])
    }

    @Test
    fun emptyOptionsAutoOpensCustomInputAndRejectsWhitespaceOnly() {
        val req = sampleQuestionRequest(
            questions = listOf(UserQuestion(id = "free", question = "Name?", options = emptyList())),
        )
        val initial = ChatRequestLogic.initialDrafts(req)
        assertTrue(initial[0].customOpen)
        assertFalse(ChatRequestLogic.isComplete(req, listOf(initial[0].copy(customText = "   "))))
        assertNotNull(ChatRequestLogic.buildAnswers(req, listOf(initial[0].copy(customText = "Pocket"))))
    }

    @Test
    fun commandPreviewsRetainWhitespaceAndOnlyUseTheirOwnPendingTool() {
        val request = ApprovalRequest("e", "s", "exec_command", callId = "c")
        val tool = ToolChatItem("c", "shell", """{"cmd":"  cat <<EOF\ntext\nEOF\n"}""",
            ToolStatus.AWAITING_APPROVAL, pendingApproval = request)
        val preview = checkNotNull(ChatRequestLogic.approvalInput(request, tool))
        assertTrue(preview.command)
        assertEquals("  cat <<EOF\ntext\nEOF\n", preview.text)
        assertNull(ChatRequestLogic.approvalInput(ApprovalRequest("e", "s", "exec_command", "c"), tool))
        val displayOnly = ToolChatItem("c", "bash", "{}", ToolStatus.AWAITING_APPROVAL,
            pendingApproval = request, meta = mapOf(AgentShellInput.KEY to AgentShellInput("{}", "bash", "pwd")))
        assertEquals("pwd", displayOnly.toolCommand()?.text)
        assertNull(ChatRequestLogic.approvalInput(request, displayOnly))
        val argv = ApprovalRequest("a", "s", "pwsh", raw = JSONObject(
            """{"path":"cwd","arguments":{"argv":["cat","a b",""]}}"""))
        assertEquals("cat 'a b' ''", ChatRequestLogic.approvalPreview(argv))
        val editor = ApprovalRequest("f", "s", "str_replace_editor", raw = JSONObject(
            """{"command":"create","path":"app.txt"}"""))
        assertEquals("app.txt", ChatRequestLogic.approvalPreview(editor))
        assertFalse(checkNotNull(ChatRequestLogic.approvalInput(editor, null)).command)
        val malformed = ApprovalRequest("g", "s", "bash", raw = JSONObject("""{"command":[1],"title":"pwd"}"""))
        assertNull(ChatRequestLogic.approvalPreview(malformed))
    }

    @Test
    fun approvalTitlesAndLocalizedReasonsMatchExpectedFallbacks() {
        val en = L10n.of(L10nLocale.En)
        assertEquals(en.chatApproveCommand, ChatRequestLogic.approvalTitle(ApprovalRequest("e1", "s", "bash"), en))
        assertEquals(en.chatApproveWrite, ChatRequestLogic.approvalTitle(ApprovalRequest("e1", "s", "write"), en))
        assertEquals(en.chatApproveEdit, ChatRequestLogic.approvalTitle(ApprovalRequest("e1", "s", "apply_patch"), en))
        assertEquals(en.chatApproveWebpage, ChatRequestLogic.approvalTitle(ApprovalRequest("e1", "s", "web_fetch"), en))
        assertEquals(en.chatApproveSearch, ChatRequestLogic.approvalTitle(ApprovalRequest("e1", "s", "web_search"), en))
        assertEquals(en.chatApproveTool("custom_tool"), ChatRequestLogic.approvalTitle(ApprovalRequest("e1", "s", "custom_tool"), en))

        val localized = ApprovalRequest(
            eventId = "e2",
            sessionId = "s",
            toolName = "bash",
            reason = "fallback",
            displayReason = mapOf("zh" to "中文原因", "en" to "English reason"),
        )
        assertEquals("中文原因", ChatRequestLogic.approvalReason(localized, "zh-CN"))
        assertEquals("English reason", ChatRequestLogic.approvalReason(localized, "ja-JP"))
        assertEquals("fallback", ChatRequestLogic.approvalReason(ApprovalRequest("e3", "s", "bash", reason = "fallback"), "en"))
    }

    private fun ticket(eventId: String, question: UserQuestionRequest): PendingHostRequest {
        val ctor = PendingHostRequest::class.java.getDeclaredConstructor(
            String::class.java, String::class.java, HostEvent::class.java,
        )
        ctor.isAccessible = true
        return ctor.newInstance("s-main", eventId, UserQuestionRequestedEvent(question))
    }

    @Test
    fun questionDraftStoreSurvivesRemountButNeverReusesRedeliveredTicketDraft() {
        val question = sampleQuestionRequest(eventId = "ev-9")
        val first = ticket("ev-9", question)
        val redelivered = ticket("ev-9", question)
        val store = QuestionDraftStore()
        val initial = ChatRequestLogic.initialDrafts(question)
        val edited = listOf(
            ChatRequestLogic.updateCustomText(
                ChatRequestLogic.toggleOption(initial[0], 0, multiSelect = false), "note",
            ),
            ChatRequestLogic.toggleOption(initial[1], 2, multiSelect = true),
        )
        store.save(first, edited)

        val restored = store.initial(first, question)
        assertEquals(edited, restored)
        assertTrue(ChatRequestLogic.isComplete(question, restored))
        assertEquals("note", restored[0].customText)
        assertTrue(restored[0].customOpen)

        // Reading a new ticket with the same eventId does not create or inherit a saved draft.
        val fresh = store.initial(redelivered, question)
        assertEquals(initial, fresh)
        assertFalse(ChatRequestLogic.isComplete(question, fresh))
        assertEquals(1, store.size())
        val secondEdit = listOf(ChatRequestLogic.updateCustomText(fresh[0], "new"), fresh[1])
        store.save(redelivered, secondEdit)
        assertEquals(2, store.size())
        store.retainOnly(listOf(redelivered))
        assertEquals(1, store.size())
        assertEquals(initial, store.initial(first, question))
        assertEquals(secondEdit, store.initial(redelivered, question))
        assertFalse(ChatRequestLogic.isComplete(question, secondEdit))
        store.clearAll()
        assertEquals(0, store.size())

        // Schedule authorization never restores free text as permission custom text.
        val scheduleQuestion = UserQuestion(
            id = "dsh-go-schedule-authorization-1", question = "Allow schedule?",
            options = listOf(QuestionOption("Allow"), QuestionOption("Deny")),
        )
        val schedule = sampleQuestionRequest(
            purpose = "schedule-authorization",
            questions = listOf(scheduleQuestion),
        )
        val unsafe = listOf(QuestionDraft(selected = setOf(0), customOpen = true, customText = "always"))
        val clean = ChatRequestLogic.restoreDrafts(schedule, unsafe)
        assertFalse(clean[0].customOpen)
        assertNull(ChatRequestLogic.customAnswer(schedule, scheduleQuestion, clean[0]))
    }

    @Test
    fun questionDeadlineLogicUsesDeviceClockHoldConfirmationAndNeverLocalTimeoutRejection() {
        val t0 = 100_000L
        var state = QuestionDeadlineLogic.apply(QuestionDeadlineState(), QuestionTimeoutEvent.Remaining(10_000L), t0)
        assertEquals(10_000L, state.remainingAt(t0))
        assertEquals(7_000L, state.remainingAt(t0 + 3_000L))
        assertEquals(0L, state.remainingAt(t0 + 20_000L))

        // Lost/failed stream keeps the last frame ticking on the device clock.
        state = QuestionDeadlineLogic.apply(state, QuestionTimeoutEvent.Failed, t0 + 3_000L)
        assertEquals(6_000L, state.remainingAt(t0 + 4_000L))

        // Hold failure re-arms the next edit or pause tap; only one hold is in flight at a time.
        val holding = QuestionDeadlineLogic.beginHold(state)!!
        assertEquals(null, QuestionDeadlineLogic.beginHold(holding))
        val failedHold = QuestionDeadlineLogic.finishHold(holding, confirmed = false)
        assertFalse(failedHold.held)
        assertFalse(failedHold.holding)
        assertEquals(5_000L, failedHold.remainingAt(t0 + 5_000L))

        // Host-confirmed hold removes the countdown permanently even if late frames arrive.
        val confirmed = QuestionDeadlineLogic.finishHold(QuestionDeadlineLogic.beginHold(failedHold)!!, confirmed = true)
        assertTrue(confirmed.held)
        assertEquals(null, confirmed.remainingAt(t0 + 500_000L))
        val afterLateFrame = QuestionDeadlineLogic.apply(confirmed, QuestionTimeoutEvent.Remaining(99_000L), t0 + 6_000L)
        assertEquals(null, afterLateFrame.remainingAt(t0 + 6_000L))
        assertEquals(null, QuestionDeadlineLogic.beginHold(afterLateFrame))

        // Host push `{held: true}` then `end` keeps held; normal end without hold clears countdown.
        var pushed = QuestionDeadlineLogic.apply(state, QuestionTimeoutEvent.Held, t0)
        pushed = QuestionDeadlineLogic.apply(pushed, QuestionTimeoutEvent.Ended, t0)
        assertTrue(pushed.held)
        assertEquals(null, pushed.remainingAt(t0))
        val ended = QuestionDeadlineLogic.apply(state, QuestionTimeoutEvent.Ended, t0)
        assertFalse(ended.held)
        assertEquals(null, ended.remainingAt(t0))
    }

    @Test
    fun continuedQuestionProducesPlainAnswerItemsAndStableContentIdentity() {
        val continued = ContinuedQuestion(
            "s-main", "call-7",
            listOf(UserQuestion("q1", "Pick?", options = listOf(QuestionOption("Alpha"), QuestionOption("Beta")))),
        )
        val copy = ContinuedQuestion(
            "s-main", "call-7",
            listOf(UserQuestion("q1", "Pick?", options = listOf(QuestionOption("Alpha"), QuestionOption("Beta")))),
        )
        assertEquals(continued, copy)
        assertEquals(continued.contentKey, copy.contentKey)
        val other = ContinuedQuestion(continued.sessionId, "call-8", continued.questions)
        assertFalse(continued == other)

        val draftRequest = continued.draftRequest()
        var drafts = ChatRequestLogic.initialDrafts(draftRequest)
        assertNull(ChatRequestLogic.answerItems(draftRequest, drafts))
        drafts = listOf(ChatRequestLogic.toggleOption(drafts[0], 0, multiSelect = false))
        assertEquals(listOf(QuestionAnswer("q1", selected = listOf("Alpha"))), ChatRequestLogic.answerItems(draftRequest, drafts))
    }

    @Test
    fun countdownSecondsRoundsUpWithoutOverflow() {
        assertEquals(0L, countdownSeconds(0L))
        assertEquals(1L, countdownSeconds(1L))
        assertEquals(1L, countdownSeconds(1_000L))
        assertEquals(2L, countdownSeconds(1_001L))
        assertEquals(9_223_372_036_854_776L, countdownSeconds(Long.MAX_VALUE))
    }

    @Test
    fun questionWaitLogicChecksEligibilityAndClearsCountdownOnEndOrFailure() {
        val qs = listOf(UserQuestion("q1", "Wait?", options = listOf(QuestionOption("Ok"))))
        assertEquals("call-1", UserQuestionRequest("e", "s", qs, waitCallId = "call-1", timed = true).timedWaitCallId)
        assertNull(UserQuestionRequest("e", "s", qs, waitCallId = "", timed = true).timedWaitCallId)
        assertNull(UserQuestionRequest("e", "s", qs, waitCallId = "   ", timed = true).timedWaitCallId)
        assertNull(UserQuestionRequest("e", "s", qs, waitCallId = null, timed = true).timedWaitCallId)
        assertNull(UserQuestionRequest("e", "s", qs, waitCallId = "call-1", timed = false).timedWaitCallId)
        assertNull(UserQuestionRequest("e", "s", qs, waitCallId = null, timed = false).timedWaitCallId)

        val t0 = 50_000L
        assertNull(QuestionWaitState().remainingAt(t0))

        var state = QuestionWaitLogic.apply(QuestionWaitState(), QuestionTimeoutEvent.Remaining(10_000L), t0)
        assertEquals(10_000L, state.remainingAt(t0))
        // Clock lag before the next tick never inflates remaining time.
        assertEquals(10_000L, state.remainingAt(t0 - 500L))
        assertEquals(6_500L, state.remainingAt(t0 + 3_500L))
        assertEquals(0L, state.remainingAt(t0 + 25_000L))

        val clamped = QuestionWaitLogic.apply(state, QuestionTimeoutEvent.Remaining(-5L), t0)
        assertEquals(0L, clamped.remainingAt(t0))

        // Held frames are ignored on timed waits.
        val afterHeld = QuestionWaitLogic.apply(state, QuestionTimeoutEvent.Held, t0 + 1_000L)
        assertEquals(9_000L, afterHeld.remainingAt(t0 + 1_000L))

        // Normal end removes countdown and rejects late frames.
        val ended = QuestionWaitLogic.apply(state, QuestionTimeoutEvent.Ended, t0 + 1_000L)
        assertTrue(ended.closed)
        assertNull(ended.remainingAt(t0 + 1_000L))
        assertNull(QuestionWaitLogic.apply(ended, QuestionTimeoutEvent.Remaining(9_000L), t0 + 2_000L).remainingAt(t0 + 2_000L))

        // Stream failure also removes wait countdown (unlike blocking deadlines).
        val failed = QuestionWaitLogic.apply(state, QuestionTimeoutEvent.Failed, t0 + 1_000L)
        assertTrue(failed.closed)
        assertNull(failed.remainingAt(t0 + 1_000L))
        assertNull(QuestionWaitLogic.apply(failed, QuestionTimeoutEvent.Remaining(9_000L), t0 + 2_000L).remainingAt(t0 + 2_000L))
    }

    @Test fun approvalInputCoversNonCommandToolsAndFormatsBothMcpSources() {
        val patchReq = ApprovalRequest(
            "e-patch", "s", "apply_patch",
            raw = JSONObject().put("input", "*** Begin Patch\n*** Update File: app/Main.kt\n*** End Patch"),
        )
        assertEquals("app/Main.kt", ChatRequestLogic.approvalPreview(patchReq))
        val fetchReq = ApprovalRequest("e-fetch", "s", "web_fetch", raw = JSONObject().put("url", "https://example.com"))
        assertEquals("https://example.com", ChatRequestLogic.approvalPreview(fetchReq))
        val searchReq = ApprovalRequest("e-search", "s", "web_search", raw = JSONObject().put("query", "compose"))
        assertEquals("compose", ChatRequestLogic.approvalPreview(searchReq))
        val mcpRaw = ApprovalRequest(
            "e-mcp-raw", "s", "mcp__docs__lookup",
            raw = JSONObject().put("arguments", JSONObject().put("topic", "themes")),
        )
        assertEquals("{\n  \"topic\": \"themes\"\n}", ChatRequestLogic.approvalPreview(mcpRaw))
        val mcpToolReq = ApprovalRequest("e-mcp-tool", "s", "mcp__docs__lookup", callId = "call-1")
        val boundTool = ToolChatItem("call-1", "mcp__docs__lookup", """{"topic":"tool"}""",
            ToolStatus.AWAITING_APPROVAL, pendingApproval = mcpToolReq)
        val preview = checkNotNull(ChatRequestLogic.approvalInput(mcpToolReq, boundTool))
        assertFalse(preview.command)
        assertEquals("{\n  \"topic\": \"tool\"\n}", preview.text)
    }

    @Test fun tappingTheSelectedSingleOptionClearsIt() {
        val picked = ChatRequestLogic.toggleOption(QuestionDraft(), 1, multiSelect = false)
        assertEquals(setOf(1), picked.selected)
        val cleared = ChatRequestLogic.toggleOption(picked, 1, multiSelect = false)
        assertTrue(cleared.selected.isEmpty())
    }
}

package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.ui.unit.IntSize
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activitySummaryReadFiles
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionTraceEvent as Event
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionTraceEvent.Kind
import io.github.kouzakiumi.dsh_pocket.nativeclient.TokenUsage
import io.github.kouzakiumi.dsh_pocket.nativeclient.TextPart
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTimelineModelTest {
    @Test fun durableQuestionReceiptsRejectUnknownDuplicateOrIncompleteAnswers() {
        val arguments = """{"questions":[{"id":"a","question":"Which?","header":"Pick"},{"id":"b","question":"Why?"}]}"""
        fun receipt(json: String, status: ToolStatus = ToolStatus.SUCCEEDED) = questionReplies(
            ToolChatItem("q", "ask_user_question", arguments, status,
                resultParts = listOf(TextPart("""{"answers":[$json]}"""))))
        val selected = """{"id":"a","selected":["one","two"],"custom":"more"}"""
        val custom = """{"id":"b","selected":[],"custom":"because"}"""
        val full = receipt("$custom,$selected")
        assertEquals(listOf("Why?", "Pick"), full.map { it.question })
        assertEquals(listOf("because", "one\ntwo\nmore"), full.map { it.answer })
        assertTrue(receipt(selected, ToolStatus.RUNNING).isEmpty())
        assertTrue(receipt(selected, ToolStatus.FAILED).isEmpty())
        assertTrue(receipt("$selected,$selected").isEmpty())
        assertTrue(receipt("""{"id":"c","selected":["bad"]}""").isEmpty())
        assertTrue(receipt("""{"id":"a","selected":[false]}""").isEmpty())
        assertTrue(receipt("""{"id":"a","selected":[],"custom":" "}""").isEmpty())
    }

    @Test fun theTurnFileCardSurvivesFoldingAndCollectsEditsAcrossAnInterjection() {
        fun edit(seq: Int) = ToolChatItem("x" + seq, "edit",
            """{"path":"a.kt","old_string":"a","new_string":"b"}""", ToolStatus.SUCCEEDED, seq = seq)
        val items = listOf(edit(2), UserChatItem(3, 1, "wait", emptyList(), emptyList()), edit(4),
            AssistantChatItem("a", "done", "", seq = 5))
        val turns = sessionTurnsOf(listOf(Event(Kind.Start, 1, 1, 1),
            Event(Kind.End, 6, 100, 1, reason = "completed")))
        val keys = chatTimelineKeys(items)
        val folded = timelineRows(items, keys, turns, false, true, emptySet())
        assertEquals(listOf("fold:turn:1:tx2", "u3", "fold:turn:1:tx4", "a", "fold:files:tx2"), folded.keys)
        assertEquals(2, sessionChanges(folded.rows.last().changes!!, turns).single().edits)
        val unfolded = timelineRows(items, keys, turns, false, false, emptySet())
        assertEquals(1, unfolded.rows.count { it.changes != null })
        assertEquals(2, unfolded.rows.count { it.groupedEdit })
        val outside = timelineRows(items, keys, emptyList(), false, false, emptySet())
        assertEquals(keys, outside.keys)
        assertFalse(outside.rows.any { it.groupedEdit })
    }

    @Test fun foldedTurnsNeverConsumeAnInterjectionOrAnExplicitFinalAnswer() {
        val turns = sessionTurnsOf(listOf(Event(Kind.Start, 1, 0, 3),
            Event(Kind.End, 12, 1000, 3, reason = "completed"),
            Event(Kind.Start, 13, 1100, 4), Event(Kind.End, 16, 1300, 4, reason = "error")))
        val rows = listOf(
            UserChatItem(2, 1, "ask", emptyList(), emptyList()),
            ToolChatItem("step", "read", "{}", ToolStatus.SUCCEEDED, seq = 3),
            AssistantChatItem("a", "before", "", seq = 4),
            UserChatItem(5, 2, "wait", emptyList(), emptyList()),
            AssistantChatItem("b", "preparing", "", seq = 6),
            AssistantChatItem("c", "answer 1", "thought", seq = 7, isFinalAnswer = true),
            ToolChatItem("again", "bash", "{}", ToolStatus.SUCCEEDED, seq = 8),
            AssistantChatItem("d", "answer 2", "", seq = 9, isFinalAnswer = true),
            ToolChatItem("failed", "bash", "{}", ToolStatus.FAILED, seq = 14),
            AssistantChatItem("e", "partial", "", seq = 15, interrupted = true),
        )
        val keys = chatTimelineKeys(rows)
        val folded = timelineRows(rows, keys, turns, false, true, emptySet())
        assertEquals(listOf("u2", "fold:turn:1:tstep", "a", "u5", "fold:turn:1:b", "c", "d", "tfailed", "e"),
            folded.keys)
        assertTrue(folded.rows[5].hideReasoning)
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 4, 6, 7, 8), folded.sourceToRow.toList())
        val opened = timelineRows(rows, keys, turns, false, true, setOf("fold:turn:1:b"))
        assertEquals("tagain", opened.keys[opened.sourceToRow[6]])
        assertFalse(opened.rows[opened.sourceToRow[5]].hideReasoning)
        assertEquals(keys, timelineRows(rows, keys, turns, false, false, emptySet()).keys)
    }

    @Test fun groupKeepsTheLiveBatchAndApprovalUntilReplacedAndRetainsNativeCards() {
        fun tool(i: Int, status: ToolStatus = ToolStatus.SUCCEEDED) =
            ToolChatItem("id" + i, "read", """{"path":"./a"}""", status)
        fun project(tools: List<ToolChatItem>, live: Boolean, old: ToolBatch? = null) =
            timelineRows(tools, chatTimelineKeys(tools), emptyList(), live, false, emptySet(), old)
        val done = (1..4).map { tool(it) }
        val active = project(done.take(2) + tool(3, ToolStatus.AWAITING_APPROVAL) + tool(4, ToolStatus.RUNNING), true)
        assertEquals(listOf("fold:tools:tid1", "tid3", "tid4"), active.keys)
        val between = project(done, true, active.liveBatch)
        assertEquals(active.keys, between.keys)
        val next = project(done + tool(5), true, between.liveBatch)
        assertEquals(listOf("fold:tools:tid1", "tid5"), next.keys)
        val card = ToolChatItem("card", "make", "{}", ToolStatus.SUCCEEDED, meta = mapOf("dsh-go/media" to "x"))
        val split = project(done + card + tool(6) + tool(7), false, next.liveBatch)
        assertEquals(listOf("fold:tools:tid1", "tcard", "tid6", "tid7"), split.keys)
        assertEquals(1, split.sourceToRow[4])
        val s = L10n.forTag("en")
        val summary = toolGroupLabel(done + tool(8, ToolStatus.FAILED), s)
        assertEquals(s.activitySummaryReadFiles(1L), summary.text)
        assertEquals(1, summary.failures)
    }

    @Test fun turnFootnotesStayOnTheLastReplyOrAfterTheLastToolAndRequireMatchingBoundaries() {
        val turns = sessionTurnsOf(listOf(
            Event(Kind.Start, 2, 0, 4), Event(Kind.Reply, 3, 100, 4, 1),
            Event(Kind.Reply, 5, 500, 4, 2, usage = TokenUsage(1100, 100), firstToken = 200),
            Event(Kind.End, 6, 1000, 4), Event(Kind.Start, 7, 1100, 5),
            Event(Kind.End, 10, 1500, 5), Event(Kind.Start, 11, 1600, 6),
        ))
        val items = listOf(
            AssistantChatItem("old", "older page", "", seq = 1),
            AssistantChatItem("a", "first", "", seq = 3, turn = 4),
            UserChatItem(4, 120, "wait", emptyList(), emptyList()),
            AssistantChatItem("b", "last", "", seq = 5, turn = 4),
            ToolChatItem("read", "read", "{}", ToolStatus.FAILED, seq = 9, callSeq = 8),
            AssistantChatItem("new", "unfinished", "", seq = 12, turn = 6),
        )
        val rows = completedTurnRows(items, turns)
        assertEquals(setOf(5, 8), rows.keys)
        assertEquals(4, rows.getValue(5).turn)
        assertEquals(5, rows.getValue(8).turn)
        assertEquals(setOf(4), completedTurnRows(items.take(3), turns).keys)
        val s = L10n.forTag("en")
        val variants = turns.first().footnoteVariants(s, true, "note")
        assertTrue(variants.first().endsWith(" · note"))
        assertTrue(variants.first().contains("1.2K tokens"))
        assertTrue(variants.drop(1).none { "note" in it })
        assertEquals(sessionSpanLabel(1000, s), variants.last())
        assertTrue(turns.first().footnoteVariants(s, false, null).none { "tokens" in it })
    }
    @Test fun referenceLabelsPreserveChineseSeparatorsEscapesAndUnfinishedFolders() {
        val raw = """Hi @[a\]b](dsh-session:ImlkIg)，@folder/file.md！@"my dir/test.md" @word"""
        assertEquals("Hi @a]b，@file.md！@test.md @word", chatMentionDisplay(raw))
        assertEquals("a@b.example", chatMentionDisplay("a@b.example"))
        assertEquals(emptyList<MentionSpan>(), mentionSpans("@folder/", editing = true))
        assertEquals("folder/", mentionSpans("@folder/ ", editing = true).single().label)
    }

    @Test fun onlyCompleteVoiceInstructionsAreExcludedFromTheDisplayedMessage() {
        assertEquals("question\nsecond", withoutAppNotes("<dsh-note>call</dsh-note>\nquestion\n<dsh-note>cut</dsh-note>second"))
        assertEquals("literal <dsh-note>", withoutAppNotes("literal <dsh-note>"))
    }
    @Test fun upwardMovementRequiresTheSameRowsAndViewport() {
        val position = TimelinePosition(first = 5, offset = 60, count = 40, viewport = IntSize(320, 580))
        assertFalse(position.movedUpFrom(null))
        assertFalse(position.movedUpFrom(position))
        assertTrue(position.copy(first = 4).movedUpFrom(position))
        assertTrue(position.copy(offset = 48).movedUpFrom(position))
        assertFalse(position.copy(first = 4, count = 41).movedUpFrom(position))
        assertFalse(position.copy(first = 4, viewport = IntSize(320, 760)).movedUpFrom(position))
    }

    @Test fun actionsFollowTheLastSettledReplyOfEachTurn() {
        val step = AssistantChatItem("a", "starting", "", seq = 1, turn = 1)
        val reply = AssistantChatItem("b", "answer", "", seq = 2, turn = 1)
        val stream = AssistantChatItem("c", "draft", "", turn = 2, streaming = true)
        val call = ToolChatItem("t", "read", "{}", ToolStatus.RUNNING)
        val interrupted = UserChatItem(4, 0, "one more question", emptyList(), emptyList())
        assertFalse(listOf(step, reply).endsReply(0))
        assertTrue(listOf(step, reply, stream).endsReply(1))
        assertFalse(listOf(step, reply, stream).endsReply(2))
        assertFalse(listOf(step, call).endsReply(0))
        assertTrue(listOf(step, interrupted, reply).endsReply(0))
    }

    @Test fun liveThinkingTailSkipsBlankLinesAndNeverStartsWithHalfAnEmoji() {
        assertEquals("first\nlast", chatThinkingTail("**first**\n  \n\nlast  "))
        val tail = chatThinkingTail("🧭" + "a".repeat(1_999))
        assertEquals("a".repeat(1_999), tail)
    }

    @Test fun userQuoteDoesNotRequotePreviousQuestionOrChangePlainText() {
        val bubble = chatBubbleText("  > old\r\n>\r\n> **question**\r\n\r\nmy answer")
        assertEquals("old\n\n**question**", bubble.quote)
        assertEquals("my answer", bubble.body)
        assertEquals("old question", chatQuotePreview(bubble.quote!!))
        for (raw in listOf("first\n> second", "    > code", "> \n\nplain", "> " + "a".repeat(40_000))) {
            assertNull(chatBubbleText(raw).quote)
            assertTrue(chatBubbleText(raw).body === raw)
        }
    }

    @Test fun secretMaskIsOnlyForDisplayAndPreviewIsBounded() {
        val secret = "sk-42" + "x".repeat(24)
        val input = "> $secret\n\n**reply** https://guest:example@localhost"
        val bubble = chatBubbleText(input)
        assertEquals(secret, bubble.quote)
        assertFalse(secret in chatQuotePreview(bubble.quote!!))
        assertEquals("reply https://guest:••••••••@localhost", chatQuotePreview(bubble.body))
        assertTrue("example" in bubble.body)
        assertFalse("test-key" in chatMaskedText("-----BEGIN PRIVATE KEY-----\ntest-key\n-----END PRIVATE KEY-----"))
        assertEquals("x".repeat(4095), chatQuotePreview("x".repeat(4095) + "🧭tail"))
    }

    @Test fun lazyMessageChunksPreserveTextAtUtf16AndCrLfBoundaries() {
        val text = "a".repeat(1023) + "🧭" + "b".repeat(1022) + "\r\n" + "尾".repeat(1_100_000)
        assertTrue(needsMessageReader(text))
        assertTrue(needsMessageReader("line\n".repeat(257)))
        assertFalse(needsMessageReader("short answer"))
        val chunks = MessageChunks(text)
        val rebuilt = buildString {
            repeat(chunks.size) { index ->
                val part = chunks[index]
                assertTrue(part.length in 1..1025)
                assertFalse(part.first().isLowSurrogate())
                assertFalse(part.last().isHighSurrogate())
                assertFalse(part.endsWith("\r"))
                append(part)
            }
        }
        assertEquals(text, rebuilt)
        assertEquals(0, MessageChunks("").size)
    }

    @Test fun duplicateKeysDoNotCollideWithProtocolKeysThatLookLikeSuffixes() {
        val item = AssistantChatItem(id = "a", text = "answer", reasoning = "", rowKey = "row")
        val reserved = AssistantChatItem(id = "b", text = "b", reasoning = "", rowKey = "row#2")
        val keys = chatTimelineKeys(listOf(item, reserved) + List(2_000) { item })
        assertEquals(2_002, keys.toSet().size)
        assertEquals(keys, chatTimelineKeys(listOf(item, reserved) + List(2_000) { item }))
    }

    @Test fun stableKeysAreUniqueAndRepeatable() {
        val items = listOf(
            UserChatItem(seq = 1, time = 0, text = "one", images = emptyList(), files = emptyList()),
            UserChatItem(seq = 1, time = 0, text = "duplicate", images = emptyList(), files = emptyList()),
            AssistantChatItem(id = "draft", text = "x", reasoning = "", rowKey = "draft"),
        )
        val first = chatTimelineKeys(items)
        assertEquals(items.size, first.distinct().size)
        assertEquals(first, chatTimelineKeys(items))
        assertEquals("u1", first.first())
        val streamed = listOf(items.first(), AssistantChatItem(id = "draft", text = "next", reasoning = ""))
        val previous = chatTimelineKeys(listOf(items.first(), items.last()))
        assertTrue(chatTimelineKeys(streamed, previous) === previous)
        assertEquals(listOf("draft", "u1"), chatTimelineKeys(streamed.reversed(), previous))
    }

    @Test fun pinnedReaderFollowsInitialAndStreamingUpdates() {
        assertTrue(chatTimelineScrollDecision(emptyList(), listOf("u1"), null, true).scrollToBottom)
        assertTrue(chatTimelineScrollDecision(listOf("u1"), listOf("u1", "a1"), null, true).scrollToBottom)
        assertFalse(chatTimelineScrollDecision(listOf("u1"), listOf("u1"), null, true).anchor != null)
    }

    @Test fun historyPrependRestoresFirstVisibleAnchor() {
        val previous = listOf("u2", "a2")
        val next = listOf("u1", "u2", "a2")
        val anchor = ChatTimelineAnchor("u2", 18)
        val decision = chatTimelineScrollDecision(previous, next, anchor, pinned = false)
        assertEquals(anchor, decision.anchor)
        assertFalse(decision.scrollToBottom)
    }

    @Test fun appendDoesNotRestoreAnchorForReaderAwayFromBottom() {
        val decision = chatTimelineScrollDecision(
            previousKeys = listOf("u1", "a1"),
            nextKeys = listOf("u1", "a1", "a2"),
            anchor = ChatTimelineAnchor("a1", 4),
            pinned = false,
        )
        assertNull(decision.anchor)
        assertFalse(decision.scrollToBottom)
    }

    @Test fun emptyPreviousListPinsReplacementSession() {
        val decision = chatTimelineScrollDecision(
            previousKeys = emptyList(),
            nextKeys = listOf("u1", "a1"),
            anchor = null,
            pinned = false,
        )
        assertTrue(decision.scrollToBottom)
    }

    @Test fun toolSummaryPrefersCommandThenPath() {
        val command = tool("bash", """{"command":"git status"}""")
        assertEquals("git status", chatToolSummary(command).detail)
        val read = tool("read", """{"file_path":"src/Main.kt"}""")
        assertEquals("src/Main.kt", chatToolSummary(read).detail)
    }

    @Test fun fileChangesComeFromResultMeta() {
        val meta = JSONObject().put(
            "diffs",
            JSONArray().put(
                JSONObject()
                    .put("path", "src/Main.kt")
                    .put("oldText", "a\nb")
                    .put("newText", "a\nB\nc"),
            ),
        )
        val change = chatFileChanges(tool("edit", "{}", meta)).single()
        assertEquals("src/Main.kt", change.path)
        assertEquals(2, change.added)
        assertEquals(1, change.removed)
        assertFalse(change.created)
        assertFalse(change.deleted)
    }

    @Test fun fileChangesFallBackToEditArguments() {
        val change = chatFileChanges(
            tool("edit", """{"file_path":"a.txt","old_string":"x","new_string":"y\nz"}"""),
        ).single()
        assertEquals("a.txt", change.path)
        assertEquals(2, change.added)
        assertEquals(1, change.removed)
    }

    @Test fun diffCountsAreBounded() {
        assertEquals(0 to 0, chatDiffCounts("same", "same"))
        assertEquals(3 to 0, chatDiffCounts(null, "a\nb\nc"))
        assertNull(chatDiffCounts("a\n".repeat(401), "b"))
    }

    @Test fun writeCreateMarksFileAsCreated() {
        val change = chatFileChanges(
            tool(
                "write",
                """{"file_path":"new.txt","content":"a\nb"}""",
                JSONObject().put("operation", "create"),
            ),
        ).single()
        assertTrue(change.created)
        assertEquals(2, change.added)
        assertEquals(0, change.removed)
    }

    @Test fun writeWithoutOperationIsModified() {
        val change = chatFileChanges(
            tool("write", """{"file_path":"existing.txt","content":"replacement"}"""),
        ).single()
        assertFalse(change.created)
        assertFalse(change.deleted)
    }

    @Test fun emptyEditSnippetDoesNotImplyDeletion() {
        val meta = JSONObject().put(
            "diffs",
            JSONArray().put(JSONObject().put("path", "old.txt").put("oldText", "x").put("newText", "")),
        )
        val change = chatFileChanges(tool("edit", "{}", meta)).single()
        assertFalse(change.created)
        assertFalse(change.deleted)
        assertEquals(0, change.added)
        assertEquals(1, change.removed)
    }

    @Test fun applyPatchGroupsHunksByPath() {
        val patch = """
            *** Begin Patch
            *** Update File: a.kt
            @@
            *** Update File: a.kt
            @@
            *** Update File: b.kt
            @@
            *** End Patch
        """.trimIndent()
        val meta = JSONObject().put(
            "diffs",
            JSONArray()
                .put(JSONObject().put("path", "a.kt").put("oldText", "a").put("newText", "a\nb"))
                .put(JSONObject().put("path", "a.kt").put("oldText", "c").put("newText", "c\nd"))
                .put(JSONObject().put("path", "b.kt").put("oldText", "x").put("newText", "y")),
        )
        val changes = chatFileChanges(tool("apply_patch", JSONObject().put("input", patch).toString(), meta))
        assertEquals(listOf("a.kt", "b.kt"), changes.map { it.path })
        assertEquals(2, changes[0].added)
        assertEquals(0, changes[0].removed)
    }

    @Test fun applyPatchDeleteMarksFileDeleted() {
        val patch = """
            *** Begin Patch
            *** Delete File: old.txt
            *** End Patch
        """.trimIndent()
        val meta = JSONObject().put(
            "diffs",
            JSONArray().put(JSONObject().put("path", "old.txt").put("oldText", "x").put("newText", "")),
        )
        val deletion = tool("apply_patch", JSONObject().put("input", patch).toString(), meta)
        val change = chatFileChanges(deletion).single()
        assertTrue(change.deleted)
        assertFalse(change.created)
        val files = chatWorkspaceFiles(
            listOf(tool("write", """{"file_path":"old.txt"}"""), deletion,
                tool("present", """{"files":[{"path":"./chart.png"},{"path":"/work-other/private"}]}"""),
                tool("read", """{"file_path":"read-only.txt"}""")),
            cwd = "/work/", presented = listOf("/work/result.pdf", "/work/../outside", "../bad", "chart.png"),
        )
        assertEquals(listOf("result.pdf", "chart.png"), files)
    }

    @Test fun mediaResultsOnlyExposeCompletedWorkspaceImagesAndVideos() {
        val media = JSONObject("""{"v":1,"kind":"video","items":[
            {"path":"/work/movie.mp4","poster":"cover.png"},{"path":"./pictures/still.webp"},
            {"path":"https://example.org/a.jpg"},{"path":"content://device/a.png"},{"path":"file:/a.mp4"},
            {"path":"/work-other/a.jpg"},{"path":"../outside.png"},{"path":"secret.txt"}]}""")
        val item = tool("get_media_result", "{}", JSONObject().put("dsh-go/media", media))
        for (status in listOf("running", "failed")) {
            media.put("status", status)
            assertTrue(chatWorkspaceFiles(listOf(item), "/work", emptyList()).isEmpty())
        }
        media.put("status", "done").put("prompt", "sunset").put("revisedPrompt", "sunset on a lake")
            .put("request", JSONObject("""{"model":"v1","provider":"a","seconds":4.8,"aspect":"16:9","res":"720p"}"""))
        val card = requireNotNull(chatMediaResult(item, "/work"))
        assertEquals("sunset", card.prompt)
        assertEquals("sunset on a lake", card.revised)
        assertEquals("pictures/still.webp", card.firstImage)
        assertEquals("movie.mp4", card.firstVideo)
        assertEquals(ChatMediaRequest("v1", null, "a", "16:9", 5, "720p"), card.request)
        assertEquals(listOf("movie.mp4", "pictures/still.webp"),
            chatWorkspaceFiles(listOf(item), "/work", listOf("movie.mp4")))
        assertEquals(listOf("pictures/still.webp"), chatMediaResult(item, null)?.files)
    }

    @Test fun groupedCountsAreUnknownWhenAnyHunkExceedsBudget() {
        val meta = JSONObject().put(
            "diffs",
            JSONArray()
                .put(JSONObject().put("path", "a.kt").put("oldText", "a\n".repeat(401)).put("newText", "b"))
                .put(JSONObject().put("path", "a.kt").put("oldText", "c").put("newText", "d")),
        )
        val change = chatFileChanges(tool("edit", "{}", meta)).single()
        assertNull(change.added)
        assertNull(change.removed)
    }

    private fun tool(name: String, arguments: String, meta: Any? = null): ToolChatItem = ToolChatItem(
        callId = "call-$name",
        name = name,
        arguments = arguments,
        status = ToolStatus.SUCCEEDED,
        meta = meta,
    )
}

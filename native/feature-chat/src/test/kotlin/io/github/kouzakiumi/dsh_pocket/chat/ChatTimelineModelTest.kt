package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeStyle
import io.github.kouzakiumi.dsh_pocket.core.design.ThemePack
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeShapeSpec
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activitySummaryCommands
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
    @Test fun terminalCommandsUseOnlySubmittedInputAndKeepTheOriginalArgv() {
        val multi = tool("bash", """{"command":"cd /root/alpha\nprintf 'ok'\nls -1 src\n","description":"检查项目结构"}""")
        assertEquals("cd /root/alpha", chatToolSummary(multi).detail)
        assertEquals("cd /root/alpha\nprintf 'ok'\nls -1 src\n", multi.toolCommand()?.text)
        assertEquals("检查项目结构", multi.toolCommand()?.description)
        assertNull(multi.toolCommand()?.parameters)
        val raw = """{"command":["bash","-lc","echo 'a b'","","*"],"cwd":"/root"}"""
        val shell = tool("exec_command", raw)
        assertEquals("""bash -lc 'echo '\''a b'\''' '' '*'""", shell.toolCommand()?.text)
        assertEquals(raw, shell.toolCommand()?.original)
        assertEquals("ls 'a b'", tool("pwsh", """{"argv":["ls","a b"]}""").toolCommand()?.text)
        val read = tool("read", """{"file_path":"x"}""", mapOf(AgentShellInput.KEY to AgentShellInput(raw, "x")))
        assertEquals(raw, read.toolCommand()?.original)
        assertNull(tool("edit", """{"command":"create"}""").toolCommand())
        for (input in listOf("""{"title":"echo not-an-input"}""", """{"command":["ls",1]}""", """{"cmd":"ls""")) {
            val parsed = checkNotNull(tool("bash", input).toolCommand())
            assertNull(parsed.text)
            assertEquals(input, parsed.parameters)
        }
    }

    @Test fun liveTerminalDisplayIsOnlyAFallbackForAnAbsentCommandField() {
        fun parse(raw: String) = checkNotNull(tool("bash", raw, mapOf(
            AgentShellInput.KEY to AgentShellInput(raw, "bash", "cd /work\nprintf 完整"),
        )).toolCommand())
        val display = parse("""{"timeout":5}""")
        assertEquals("cd /work\nprintf 完整", display.text)
        assertNull(display.submittedText)
        assertEquals("""{"timeout":5}""", display.parameters)
        assertEquals("ls -l", parse("""{"command":"ls -l"}""").text)
        assertEquals("pwd", parse("""{"cmd":"pwd"}""").text)
        assertEquals("cat 'a b'", parse("""{"argv":["cat","a b"]}""").text)
        for (raw in listOf("""{"command":""}""", """{"cmd":1}""", """{"argv":"ls"}""", """{"cmd":"ls""")) {
            assertNull(parse(raw).text)
        }
    }

    @Test fun bevelPanelsMirrorOnlyTheInnerCorners() {
        val style = DshThemeStyle.build(ThemePack.TERMINAL_NOIR, darkTheme = true)
        val left = style.chatPanelShape(fromStart = true) as CutCornerShape
        val right = style.chatPanelShape(fromStart = false) as CutCornerShape
        val size = Size(300f, 620f)
        val density = Density(1f)
        assertEquals(0f, left.topStart.toPx(size, density), 0f)
        assertEquals(0f, right.bottomEnd.toPx(size, density), 0f)
        assertTrue(left.topEnd.toPx(size, density) > 0f)
        assertEquals(left.topEnd, right.topStart)
        assertEquals(left.bottomEnd, right.bottomStart)
    }

    @Test fun readCodeUsesContiguousWindowPositionsAndThePathBeforeTheLanguageHint() {
        val meta = mapOf("lang" to "js", "lines" to listOf(
            mapOf("number" to 40, "text" to "val a = 3"),
            mapOf("number" to 41, "text" to "  // hello"),
        ))
        val read = tool("read", """{"path":"src/Build.KT"}""", meta)
        val preview = checkNotNull(read.codePreview("raw", emptyList()))
        assertEquals(40, preview.firstLine)
        assertEquals("src/Build.KT", preview.path)
        assertEquals("kotlin", preview.block.language)
        assertEquals("val a = 3\n  // hello", preview.block.code)
        val fallback = tool("read", "{}", meta).codePreview("", emptyList())
        assertEquals("javascript", fallback?.block?.language)
        val text = "8: one\n10: two"
        val gap = ToolChatItem("call", "read", "{}", ToolStatus.SUCCEEDED, resultParts = listOf(TextPart(text)))
        val plain = checkNotNull(gap.codePreview(text, emptyList()))
        assertNull(plain.firstLine)
        assertEquals(text, plain.block.code)
    }

    @Test fun configurationAndScriptToolPreviewsUseTheSameGrammarAsFences() {
        val read = tool("read", """{"path":".github/workflows/check.yml"}""")
        val readBlock = checkNotNull(read.codePreview("name: Build", emptyList())).block
        assertEquals("yaml", readBlock.language)
        assertTrue(highlightCode(readBlock.code, readBlock.language).spanStyles.any { it.start == 0 })
        val write = tool("write", """{"file_path":"scripts/check.ps1","content":"Get-Item ."}""")
        val writeBlock = checkNotNull(write.codePreview("done", chatFileChanges(write))).block
        assertEquals("powershell", writeBlock.language)
        assertTrue(highlightCode(writeBlock.code, writeBlock.language).spanStyles.any { it.start == 0 })
    }

    @Test fun verifiedDiffAndWrittenContentRemainDistinctFromPlansErrorsAndArbitraryLists() {
        val edit = tool("edit", """{"file_path":"a.py","old_string":"alpha","new_string":"beta"}""")
        val diff = checkNotNull(edit.codePreview("updated", chatFileChanges(edit)))
        assertEquals("diff", diff.block.language)
        assertTrue(diff.block.code.contains("-alpha\n+beta"))
        assertFalse(diff.replacesResult)
        val created = tool("write", """{"file_path":"a.py","content":"# code"}""")
        val body = checkNotNull(created.codePreview("written", chatFileChanges(created)))
        assertEquals("python", body.block.language)
        assertEquals("# code", body.block.code)
        val raw = "--- before\n+++ after\n-old\n+new"
        val shell = tool("bash", "{}")
        assertEquals(raw, shell.codePreview(raw, emptyList())?.block?.code)
        assertEquals("diff", shell.codePreview("@@ -8,1 +8,1 @@\n+line", emptyList())?.block?.language)
        assertNull(shell.codePreview("- list\n+ item", emptyList()))
        val failed = ToolChatItem("fail", "edit", edit.arguments, ToolStatus.FAILED)
        assertNull(failed.codePreview(raw, chatFileChanges(edit)))
        val proposed = tool("apply_patch", JSONObject().put("input", "*** Update File: a.py\n-old\n+new").toString())
        assertNull(proposed.codePreview("skipped", chatFileChanges(proposed)))
    }

    @Test fun savedAndLiveLaneSequencesAreIndependentEvenWhenBothStartAtOne() {
        fun call(id: String, seq: Int) = ToolChatItem(id, "read", "{}", ToolStatus.SUCCEEDED, seq = seq)
        val savedRows = listOf(call("saved1", 2), call("saved2", 3))
        val all = savedRows + call("live", 2)
        val keys = chatTimelineKeys(all)
        val done = SessionTurn(1, 1, 4, 10, 20, "completed", emptyList())
        val open = SessionTurn(1, 1, null, 30, null, null, emptyList())
        val saved = ChatTurnLayout(savedRows, listOf(done), running = false, foldCompletedTurns = true)
        val rows = timelineRows(all, keys, listOf(open), true, true, emptySet(), saved = saved)
        assertEquals(listOf("fold:turn:1:tsaved1", "tlive"), rows.keys)
        assertEquals(listOf(0, 0, 1), rows.sourceToRow.toList())
        val partial = ChatTurnLayout(savedRows, emptyList(), running = false, foldCompletedTurns = true)
        val unresolved = timelineRows(all, keys, emptyList(), true, true, emptySet(), saved = partial)
        assertEquals(keys, unresolved.keys)
        assertTrue(unresolved.rows.none { it.disclosure != null })
    }

    @Test fun agentProjectionDropsOnlyEmptyPlaceholdersAndKeepsTheAnimatingDraft() {
        val draft = AssistantChatItem("draft", "", "", streaming = true)
        val blank = AssistantChatItem("blank", "  ", "\n")
        val visible = listOf(
            AssistantChatItem("thought", "", "thinking"),
            AssistantChatItem("stop", "", "", interrupted = true),
            AssistantChatItem("text", "answer", ""),
        )
        assertTrue(visible === agentDisplayItems(visible, fluid = false))
        val items = listOf(blank) + visible + draft
        assertEquals(visible, agentDisplayItems(items, fluid = false))
        assertEquals(visible + draft, agentDisplayItems(items, fluid = true))
        assertEquals(5, items.size)
    }

    @Test fun sessionRenderCacheHasAnIndependentLifetimeAndEvictsOldLargeReplies() {
        val text = "# Heading\n\n" + "table value ".repeat(500)
        val cache = TimelineMarkdownCache()
        val old = cache.read(text, false)
        assertTrue(old === cache.read(text, false))
        assertFalse(old === cache.read(text, true))
        assertFalse(old === TimelineMarkdownCache().read(text, false))
        repeat(25) { cache.read(text + it, false) }
        assertFalse(old === cache.read(text, false))
    }

    @Test fun replySlicesKeepTheOriginalSourceAndNeverSplitCrLfOrASurrogate() {
        val prefix = "a".repeat(3999) + "🌸" + "row\r\n".repeat(270)
        val parts = replySlices("a", prefix)
        assertTrue(parts.size >= 3)
        assertTrue(parts.all { it.fullReader })
        assertEquals(prefix, parts.joinToString("") { prefix.substring(it.start, it.end ?: prefix.length) })
        for (part in parts) {
            assertFalse(prefix[part.start].isLowSurrogate())
            assertFalse(prefix[part.start] == '\n' && prefix[part.start - 1] == '\r')
        }
        assertEquals(parts, replySlices("a", prefix + "more"))
        val rows = listOf(AssistantChatItem("a", prefix, ""), UserChatItem(4, 0, "after", emptyList(), emptyList()))
        val shown = timelineRows(rows, chatTimelineKeys(rows), emptyList(), false, false, emptySet(), slices = mapOf(0 to parts))
        assertEquals(listOf(0, parts.size), shown.sourceToRow.toList())
        assertEquals(shown.rows.size, shown.keys.toSet().size)
        assertTrue(replySlices("chart", "~~~dsh-ui\n" + "a".repeat(6000) + "\n~~~").isEmpty())
        assertTrue(replySlices("giant", "b".repeat(512_001)).isEmpty())
    }

    @Test fun lateMarkdownKeepsWholeLiteralPagesWithoutSplittingTheRichTail() {
        val body = "plain\n".repeat(120)
        val code = "~~~kotlin\n" + "run()\n".repeat(105) + "~~~"
        val reply = body + code
        val before = replySlices("a", body)
        val after = replySlices("a", reply)
        assertEquals(2, after.size)
        assertEquals(before.first(), after.first())
        assertEquals(before.last().start, after.last().start)
        assertTrue(after.last().markdown)
        assertEquals(reply, after.joinToString("") { reply.substring(it.start, it.end ?: reply.length) })
        val line = "a".repeat(ChatMarkdownParser.MAX_CHUNK_CHARS)
        assertTrue(replySlices("a", line + "# not a heading").isEmpty())
    }

    @Test fun onlyChildToolsCanProposeAnIdAndTheRecordedIdWinsOverPrintedOutput() {
        fun child(name: String, meta: Any? = null, args: String = "{}", result: String = "started subagent alt-1") =
            ToolChatItem("id", name, args, ToolStatus.SUCCEEDED, resultParts = listOf(TextPart(result)), meta = meta).childId()
        assertEquals("child", child("subagent", mapOf("subagentId" to "child")))
        assertEquals("worker", child("subagent_fork", JSONObject("""{"kind":"activation","name":"worker"}""")))
        assertEquals("alt-1", child("subagent"))
        assertEquals("left", child("send_message", args = """{"agent":"left"}"""))
        assertEquals("right", child("interrupt_agent", args = """{"agent_id":"right"}"""))
        assertNull(child("bash", mapOf("subagentId" to "child")))
        assertNull(child("subagent", result = "no started subagent child"))
        assertNull(child("send_message", args = """{"agent":123}"""))
    }

    @Test fun agentAliasesHaveTheSameLocalizedLabelsIconsAndTonesAsNativeActions() {
        val aliases = mapOf(
            "Bash" to "bash", "PowerShell" to "bash", "execute" to "bash", "user_shell" to "bash",
            "Read" to "read", "Edit" to "edit", "MultiEdit" to "edit", "NotebookEdit" to "edit", "Write" to "write",
            "Glob" to "glob", "Grep" to "grep", "search" to "grep", "WebSearch" to "web_search", "WebFetch" to "web_fetch",
            "Agent" to "subagent", "Task" to "subagent", "collab_agent" to "subagent", "view_image" to "read_image",
            "TodoWrite" to "todo_write", "AskUserQuestion" to "ask_user_question", "Skill" to "skill",
        )
        for (language in listOf("en", "zh")) {
            val s = L10n.forTag(language)
            for ((alias, name) in aliases) assertEquals(alias, toolHeading(name, s, "{}"), toolHeading(alias, s, "{}"))
            assertEquals("vendor.Read", toolHeading("vendor.Read", s, "{}").label)
            assertEquals("Read", toolHeading("mcp__files__Read", s, "{}").label)
        }
    }

    @Test fun processRowsLabelKnownActionsAndOnlyRemoveTheHostIncompleteSearchNote() {
        val en = L10n.forTag("en")
        assertEquals("Run", toolHeading("bash", en, "{}").label)
        assertEquals(0xe04d, toolHeading("pwsh", en, "{}").icon)
        assertEquals("lookup", toolHeading("mcp__files__lookup", en, "{}").label)
        val raw = "matches\npermission denied\n(Incomplete result: ripgrep reported an error for part of this search.)"
        fun output(name: String) = ToolOutput(ToolChatItem("x", name, "{}", ToolStatus.SUCCEEDED,
            resultParts = listOf(TextPart(raw))))
        assertTrue(output("grep").incomplete)
        assertEquals("matches\npermission denied", output("glob").text)
        assertEquals(raw, output("read").text)
        assertTrue(ToolOutput(ToolChatItem("id", "bash", "{}", ToolStatus.FAILED,
            resultParts = listOf(TextPart("no sandbox backend is usable")))).blocked)
    }

    @Test fun arrivalsIgnorePrependsRegroupingAndDisclosureButIncludeTheActualNewTail() {
        val raw = listOf("u1", "t1", "t2", "t3", "a4")
        val visible = listOf("u1", "fold:tools:t1", "a4")
        val keys = listOf("older") + raw + listOf("u5", "t6", "a7")
        val items = keys.mapIndexed { index, key -> TimelineRow(key, index) }
        val display = TimelineRows(items, IntArray(items.size) { it }, null)
        assertTrue(newTimelineRows(emptyList(), emptyList(), keys, display).isEmpty())
        assertEquals(mapOf("u5" to 0, "t6" to 1, "a7" to 2), newTimelineRows(raw, visible, keys, display))
        assertTrue(newTimelineRows(raw, visible, raw, TimelineRows(
            raw.mapIndexed { i, k -> TimelineRow(k, i) }, IntArray(raw.size) { it }, null)).isEmpty())
        val regrouped = TimelineRows(listOf(TimelineRow("u1", 0),
            TimelineRow("fold:tools:t1", 1, TimelineDisclosure.Tools(emptyList()))), intArrayOf(0, 1, 1, 1), null)
        assertTrue(newTimelineRows(raw.take(3), raw.take(3), raw.take(4), regrouped).isEmpty())
        val tail = AssistantChatItem("a4", "hello", "")
        assertFalse(tailAdvanced(tail, AssistantChatItem("a4", "hello", "")))
        assertTrue(tailAdvanced(tail, AssistantChatItem("a4", "hello!", "")))
        assertFalse(tailAdvanced(tail, AssistantChatItem("a5", "another", "")))
    }

    @Test fun teamToolDetailsUseTheOriginalRevisionAndDoNotInventAResultForInvalidTasks() {
        val zh = L10n.forTag("zh")
        fun receipt(name: String, json: String, status: ToolStatus = ToolStatus.SUCCEEDED) =
            checkNotNull(teamToolText(ToolChatItem("id", name, """{"action":"claim","expected_revision":1}""",
                status, resultParts = listOf(TextPart(json))), zh))
        val body = """{"tasks":[{"id":"t1","subject":"Work","status":"pending","ownerName":"A",
            "revision":7,"blockedBy":["t0"],"writeScopes":["src"],"writeScopeWarnings":["overlap"]}],"nextCursor":8}"""
        val board = receipt("team_task_list", body)
        assertEquals("1 项任务", board.summary)
        assertTrue("修订版本 · 1" in board.arguments)
        for (expected in listOf("t1", "Work", "A", "修订版本 · 7", "t0", "src", "overlap", "下一页位置 8"))
            assertTrue(expected, expected in board.result)
        assertTrue(receipt("team_task_list", body, ToolStatus.FAILED).result.isEmpty())
        assertTrue(receipt("team_task_list", body.replace("subject", "unknown")).result.isEmpty())
        assertEquals("等待超时", receipt("wait_agent", """{"timedOut":true}""").result)
        assertEquals("运行中 2 / 5", receipt("list_agents", "Subagent capacity: running=2, limit=5\nA [running] — ok").summary)
    }

    @Test fun taskReceiptsDescribeAppliedWorkBeforePrioritiesAndIgnoreUntrustedProgress() {
        val strings = L10n.forTag("en")
        val receipt = JSONObject("""{"version":1,"tree":"t","title":"Applied","before":0.5,"after":1,"total":1,
            "tasks":[{"id":"a","title":"Published","status":"done","before":0,"after":1,"note":"first"}]}""")
        fun summary(status: ToolStatus, receipt: Any) = checkNotNull(planToolText(ToolChatItem(
            "id", "timeline_tasks", """{"tasks":[{"id":"a","parent":null,"done":[1,2]}]}""", status,
            resultParts = listOf(TextPart("""{"priorities":[{"title":"Review","progress":0.25}]}""")),
            meta = mapOf("timeline" to receipt),
        ), strings))
        val ok = summary(ToolStatus.SUCCEEDED, receipt)
        assertTrue("1/2" in ok.arguments)
        assertTrue(ok.result.startsWith("Applied · 50% → 100%"))
        assertTrue("Published" in ok.result && "0% → 100%" in ok.result)
        assertTrue(ok.result.indexOf("Published") < ok.result.indexOf("Review"))
        assertTrue("first" in checkNotNull(ok.receipt))
        assertTrue(summary(ToolStatus.FAILED, receipt).result.isEmpty())
        val invalid = summary(ToolStatus.SUCCEEDED, receipt.put("after", 1.5))
        assertFalse(invalid.result.contains("Applied"))
        assertTrue(invalid.result.contains("Review · 25%"))
        assertNull(planToolText(ToolChatItem("id", "other", "{}", ToolStatus.SUCCEEDED), strings))
    }

    @Test fun taskReadShowsControlsAndBoundsTheTaskExcerptWithoutDiscardingTheResult() {
        val tasks = JSONArray()
        repeat(25) { tasks.put(JSONObject().put("title", "task-" + it)) }
        val raw = JSONObject("""{"tree":{"title":"Root"},"annotations":[{"text":"pause here",
            "control":{"action":"pause","delivery":"unknown"},"reply":{"text":"checking"}}],
            "report":{"summary":{"userActions":["pick a host"]}}}""").put("tasks", tasks).toString()
        val item = ToolChatItem("id", "timeline_read", "{}", ToolStatus.SUCCEEDED, resultParts = listOf(TextPart(raw)))
        val text = checkNotNull(planToolText(item, L10n.forTag("zh"))).result
        assertTrue("task-23" in text && "task-24" !in text && "task-24" in item.resultText)
        assertTrue("pause here" in text && "checking" in text && "pick a host" in text)
    }

    @Test fun selectedSpeechOmitsCredentialsEvenIfTheHandlesCutThemInHalf() {
        val key = "sk-" + "1234567890".repeat(3)
        val full = "before $key after"
        assertEquals("before  after", speakableSelection(full, full))
        assertEquals("before ", speakableSelection("before " + key.take(7), full))
        assertEquals(" after", speakableSelection(key.takeLast(4) + " after", full))
        assertEquals("", speakableSelection(" 4567890 ", full))
        assertEquals("before", speakableSelection("before", full))
        assertEquals("a", speakableSelection("a", full))
    }

    @Test fun peerToolRunsShareEarlierAsksButNeverHideApprovalOrMixTurns() {
        fun call(id: String, name: String, args: String = "{}", result: String = "",
                 status: ToolStatus = ToolStatus.SUCCEEDED) =
            ToolChatItem(id, name, args, status,
                resultParts = if (result.isEmpty()) emptyList() else listOf(TextPart(result)))
        val first = call("a", "peers_send", """{"to":"codex","message":"Review"}""",
            "a1 is with room/r1/codex@pc. Call wait if you need the answer now.")
        val second = call("b", "peers_send", """{"to":"acp:custom","message":"Check"}""",
            "a2 is with Goose v1.2 (acp:custom/s1). Call wait if needed.")
        val reply = call("r", "peers_wait", result = "acp:custom/s1 answered a2:\n\nOK")
        val waiting = call("w", "peers_wait", status = ToolStatus.RUNNING)
        val approval = call("p", "peers_send", status = ToolStatus.AWAITING_APPROVAL)
        val items = listOf(first, second, call("middle", "read"), reply, waiting, approval)
        val display = timelineRows(items, items.map { it.key }, emptyList(), true, false, emptySet())
        assertEquals(listOf(0, 0, 1, 2, 2, 3), display.sourceToRow.toList())
        assertEquals("Goose v1.2", display.rows.first().peerTalk!!.lines.last().entry.label)
        val open = display.rows[2].peerTalk!!
        assertTrue(open.live)
        assertEquals(setOf("room/r1/codex@pc"), open.awaited)
        assertEquals("OK", open.lines.single().entry.text)
        assertNull(display.rows.last().peerTalk)
        assertFalse(call("d", "peers_send", status = ToolStatus.DENIED).canJoinPeerTalk())
        assertFalse(call("f", "peers_wait", status = ToolStatus.FAILED).canJoinPeerTalk())
        val next = listOf(first, UserChatItem(3, 0, "Another", emptyList(), emptyList()), waiting)
        val fresh = timelineRows(next, next.map { it.key }, emptyList(), true, false, emptySet())
        assertTrue(fresh.rows.last().peerTalk!!.awaited.isEmpty())
    }

    @Test fun peerWaitCombinesRepeatedAsksButRetainsBothNotesAndNamesTheReplyTarget() {
        val ask = "a3 from Codex (codex/1), another agent working for the same person:\n\nBranch?\n\n" +
            "What you say last in this turn goes back as the answer; one line."
        fun wait(id: String, note: String) = ToolChatItem(id, "peers_wait", "{}", ToolStatus.SUCCEEDED,
            resultParts = listOf(TextPart("$ask\n\nA note from dsh/s1:\n$note")))
        val reply = ToolChatItem("c", "peers_send", """{"reply_to":"a3","message":"main"}""", ToolStatus.SUCCEEDED)
        val talk = PeerTurn().talk(listOf(wait("a", "one"), wait("b", "two"), reply), live = false)!!
        assertEquals(listOf("Branch?", "one", "two", "main"), talk.lines.map { it.entry.text })
        assertEquals("codex/1", talk.lines.last().entry.address)
        assertTrue(talk.lines.last().mine)
        assertFalse(talk.live)
    }

    private val peerView = "room/r1 \"Review\", in /work/dsh.go. You are claude \"Tea\". " +
        "Also here: codex-2 \"Lime\", the person. The names in quotes are what the person calls each of you.\n"

    @Test fun peerQuestionsNeedTheHostTrailerAfterResumeAndNotesCannotStealAHumanPrompt() {
        val ask = "a3 from Codex (codex/01a2), another agent working for the same person:\n\nCheck the lock"
        val note = "A note from Codex (codex/1):\nUpdated"
        assertNull(parsePeerDelivery("uuid", note))
        assertNull(parsePeerDelivery(null, ask))
        assertNull(parsePeerDelivery("u", "Alice answered a3:\n\nHello"))
        assertEquals("Check the lock", parsePeerDelivery("peer-1", ask)!!.entries.single().text)
        for (punctuation in listOf(".", ";")) {
            val text = ask + "\n\nWhat you say last in this turn goes back as the answer" + punctuation +
                " begin with one line.\n\nSaid in room/r1 since you last looked:\n" +
                "- agy: Updated [all of it: read room/r1]"
            val message = parsePeerDelivery("disk", text.replace("\n", "\r\n"))!!
            assertEquals(PeerKind.Ask, message.entries.single().kind)
            assertEquals("Check the lock", message.entries.single().text)
            assertEquals("a3", message.entries.single().ask)
            assertEquals("Updated", message.rooms.getValue("r1").news.single().body)
            assertNull(parsePeerDelivery("disk", text.replace("codex/01a2", "unknown/test")))
        }
        val fallback = parsePeerDelivery("peer-3", "New protocol\n\nDetails")!!.entries.single()
        assertEquals(PeerKind.Notice, fallback.kind)
        assertEquals("New protocol\n\nDetails", fallback.text)
    }

    @Test fun multiplePeerAnswersPreserveOrderSilenceAndLengthWithoutWaitGlue() {
        val delivery = parsePeerDelivery("peer-9", "A note from DSH (dsh/s1):\nthe API changed\n\n" +
            "You can answer it now:\n\nClaude Agent (claude/9) answered a3:\n\nTwo problems.\n\n" +
            "… (cut; read(from: \"a3\") gives all 18000 characters)\n\n" +
            "Codex (codex/1) ended its turn without answering a4.\n\ncodex/2 could not answer a5: out of credit\n\n" +
            "dsh@host answered a7:\n\n(it finished without saying anything)\n\n" +
            "Still open: a6 (Codex (codex/3)).\n\nSaid in room/r1 since you last looked:\n- claude: Done")!!
        assertEquals(listOf("the API changed", "Two problems.", "", "out of credit", ""), delivery.entries.map { it.text })
        assertEquals(listOf("", "a3", "a4", "a5", "a7"), delivery.entries.map { it.ask })
        assertTrue(delivery.entries.last().emptyReply)
        assertEquals(18_000L, delivery.entries[1].fullLength)
        val send = ToolChatItem("t", "peers_send", """{"message":"Which branch?"}""", ToolStatus.SUCCEEDED,
            resultParts = listOf(TextPart("a3 is with Claude (claude/9).")))
        assertEquals("Which branch?", peerQuestions(listOf(send))["a3"])
    }

    @Test fun restoredRoomsSeparateTheTaskListAndUnreadUpdatesFromTheDirectedMessage() {
        val context = peerView + "Tasks:\n- t1 \"Fix\": yours, 1 of 2 steps\n  Review the lock\n" +
            "- t2 \"Test\": done by codex-2: clean\nNew:\n- codex-2 to claude: done (with test.png: private)\n" +
            "- (3 before these are not shown: read room/r1)"
        val text = "A note from codex/1:\nUpdated\n\nThe person says to you in room/r1:\n\nLook here\n\n" +
            "Files that came with it:\n- crash.png (image/png, 14 bytes): /private/hidden.png\n" +
            "Pictures are also attached as images, if you can see them.\n\n" +
            "What you say last goes back to the person.\n\n$context"
        val parsed = parsePeerDelivery("disk", text)!!
        assertEquals(listOf("Updated", "Look here"), parsed.entries.map { it.text })
        assertEquals("crash.png", parsed.entries.last().files.single().name)
        val room = parsed.rooms.getValue("r1")
        val s = L10n.forTag("en")
        assertEquals("Lime", peerIdentity("room/r1/codex-2@pc", "", room, s).name)
        assertEquals("Kiro CLI", peerIdentity("room/r1/kiro-2@pc", "", null, s).name)
        assertEquals("Codex", peerIdentity("codex/session", "Codex Agent", null, s).name)
        assertEquals("Antigravity", peerIdentity("agy", "", room, s).name)
        assertEquals("Review the lock", room.tasks.first().detail)
        assertEquals(listOf("test.png"), room.news.first().files)
        assertEquals(3L, room.news.last().omitted)
        fun wake(start: String) = parsePeerDelivery(null, "$start\n\n$context")!!.entries.single()
        assertEquals("Review the lock", wake("The person asks everybody in room/r1 the same, each on their own.").text)
        val reminder = wake("The person did not allow what you wanted to do. You still have t1 \"Fix\" in room/r1.")
        assertTrue(reminder.refused)
        assertEquals("Review the lock", reminder.text)
        assertEquals("Why?", wake("You asked the person about t1 \"Fix\": Why?\nThe answer: Yes\n\nGo on with it.").quote)
        assertEquals(PeerKind.Review, wake("Every task in room/r1 is done. Review it.").kind)
    }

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
        val delivered = timelineRows(items, keys, turns, false, true, emptySet(), artifactEnds = setOf(6, 7))
        assertEquals(folded.keys + "fold:artifacts:6", delivered.keys)
        assertEquals(6, delivered.rows.last().artifactEnd)
        assertTrue(folded.sourceToRow.contentEquals(delivered.sourceToRow))
        val outside = timelineRows(items, keys, emptyList(), false, false, emptySet())
        assertEquals(keys, outside.keys)
        assertFalse(outside.rows.any { it.groupedEdit })
    }

    @Test fun completedToolViewStaysOnceBeforeTheAnswerWhenReopeningItsProcess() {
        val turns = sessionTurnsOf(listOf(Event(Kind.Start, 1, 0, 3),
            Event(Kind.End, 6, 1000, 3, reason = "completed")))
        val meta = mapOf("dsh-go/view" to mapOf("type" to "metric", "value" to "21°"))
        fun item(status: ToolStatus) = ToolChatItem("forecast", "weather", "{}", status, seq = 3, meta = meta)
        assertEquals(null, item(ToolStatus.FAILED).pluginView())
        val tool = item(ToolStatus.SUCCEEDED)
        assertEquals(meta["dsh-go/view"], tool.pluginView())
        val rows = listOf(tool, AssistantChatItem("a", "answer", "", seq = 4))
        val view = ChatPluginToolCard("Tokyo") {}
        fun display(expanded: Set<String>) = timelineRows(rows, chatTimelineKeys(rows), turns, false,
            true, expanded, cards = mapOf(tool to view))
        val folded = display(emptySet())
        assertEquals(listOf("fold:turn:1:tforecast", "fold:card:tforecast", "a"), folded.keys)
        assertEquals(listOf(0, 2), folded.sourceToRow.toList())
        val open = display(setOf(folded.keys.first()))
        assertTrue(open.rows[1].cardOutside)
        assertEquals(listOf(0..1), open.openBlocks)
        assertEquals(view, open.rows.single { it.cardOnly != null }.cardOnly)
        assertEquals(listOf(1, 3), open.sourceToRow.toList())
    }

    @Test fun aSingleCommandKeepsItsRowAndGroupedFailuresStayVisibleWhenTheAssistantFinishes() {
        val turns = sessionTurnsOf(listOf(Event(Kind.Start, 1, 0, 3),
            Event(Kind.End, 6, 1000, 3, reason = "completed")))
        val failed = ToolChatItem("fail", "bash", "{}", ToolStatus.FAILED, seq = 2)
        val second = ToolChatItem("pwd", "bash", """{"command":"pwd"}""", ToolStatus.SUCCEEDED, seq = 3)
        val answer = AssistantChatItem("answer", "done", "", seq = 5, isFinalAnswer = true)
        fun display(vararg calls: ToolChatItem): TimelineRows {
            val items = calls.toList() + answer
            return timelineRows(items, chatTimelineKeys(items), turns, false, true, emptySet())
        }
        assertEquals(listOf("tfail", "answer"), display(failed).keys)
        assertEquals(listOf("tpwd", "answer"), display(second).keys)
        val group = display(failed, second).rows.first().disclosure as TimelineDisclosure.Process
        val strings = L10n.forTag("zh")
        val label = processLabel(group, buildChatTimelineLabels(strings))
        assertEquals(1, label.failures)
        assertFalse(label.text.contains("已完成"))
        assertTrue(label.text.contains("2"))
    }

    @Test fun disclosureBoundsUseLazyRowsAndExcludeTheAnswerAndFollowingPrompt() {
        val turns = sessionTurnsOf(listOf(Event(Kind.Start, 1, 0, 3),
            Event(Kind.End, 6, 1000, 3, reason = "completed")))
        val items = (1..3).map { ToolChatItem("cmd" + it, "bash", "{}", ToolStatus.SUCCEEDED, seq = it + 1) } +
            AssistantChatItem("answer", "done", "", seq = 5, isFinalAnswer = true) +
            UserChatItem(7, 0, "again", emptyList(), emptyList())
        fun display(vararg opened: String) = timelineRows(items, chatTimelineKeys(items), turns,
            running = false, foldCompleted = true, expanded = opened.toSet(), withHistory = true)
        val process = "fold:turn:1:tcmd1"
        val group = "fold:tools:tcmd1"
        assertTrue(display(group).openBlocks.isEmpty())
        assertEquals(listOf(1..2), display(process).openBlocks)
        val both = display(group, process)
        assertEquals(listOf(1..5, 2..5), both.openBlocks)
        assertEquals(listOf(3, 4, 5, 6, 7), both.sourceToRow.toList())
        assertEquals(listOf("answer", "u7"), both.keys.takeLast(2))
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
        assertEquals(listOf(4..5), opened.openBlocks)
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
    @Test fun fluidFollowingUsesFrameTimeAndAlwaysFinishesTheLastPixel() {
        assertEquals(0, chatFollowStep(0, 16_000_000L))
        assertEquals(1, chatFollowStep(1, 8_000_000L))
        assertEquals(63, chatFollowStep(100, 70_000_000L))
        val first = chatFollowStep(100, 35_000_000L)
        val second = chatFollowStep(100 - first, 35_000_000L)
        assertEquals(63, first + second)
        assertEquals(100, chatFollowStep(100, 800_000_000L))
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
        assertEquals("Main.kt · src", chatToolSummary(read).detail)
        assertEquals("Build.kt · C:/long/src", chatToolSummary(tool("read",
            """{"path":"C:\\long\\src\\Build.kt"}""")).detail)
        assertNull(chatToolSummary(tool("other", """{"raw":{"key":"private"}}""")).detail)
        assertEquals("Sync files", chatToolSummary(tool("other", """{"title":"Sync files"}""")).detail)
    }

    @Test fun fortyThreeChangedFilesReachThePagerWithoutASecondTwentyFileCutoff() {
        val paths = (1..43).map { "src/edit-$it.kt" }
        val meta = mapOf("diffs" to paths.map { mapOf("path" to it, "oldText" to "a", "newText" to "b") })
        val changes = chatFileChanges(tool("apply_patch", "{}", meta))
        assertEquals(paths, changes.map { it.path })
        assertEquals(paths, chatPatchPaths(paths.joinToString("\n") { "*** Update File: $it" }))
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

    @Test fun generatedFileFactsFollowTheAcceptedNormalizedPathAndNeverARejectedItemOrPoster() {
        val raw = JSONObject("""{"kind":"image","status":"done","request":{"label":"Seedream 5.0","n":2},
            "items":[{"path":"/other/cat-1.png","width":99,"height":100},
                {"path":"./cat-1.png","width":1536,"height":2048.0,"poster":"private.png"},
                {"path":"/work/cat-1.png","width":10,"height":11},
                {"path":"sub/cat-2.png","width":1024,"height":768},
                {"path":"../cat.png"},{"path":"data:fake.png"},{"path":"https://example.test/secret.png"}],
            "cost":{"estimate":0.6},"provenance":{"c2pa":true,"implicitLabel":true,"visibleMark":false}}""")
        val item = tool("get_media_result", "{}", JSONObject().put("dsh-go/media", raw))
        val card = requireNotNull(chatMediaResult(item, "/work"))
        assertEquals(listOf("cat-1.png", "sub/cat-2.png"), card.files)
        assertEquals(card.files, card.fileInfo.keys.toList())
        assertEquals(ChatMediaFile(1536, 2048), card.fileInfo["cat-1.png"])
        assertEquals(ChatMediaFile(1024, 768), card.fileInfo["sub/cat-2.png"])
        assertEquals(ChatMediaCost(0.6, "CNY"), card.cost)
        assertEquals(ChatMediaProvenance(c2pa = true, implicitLabel = true), card.provenance)
        raw.put("status", "running")
        assertTrue(requireNotNull(chatMediaResult(item, "/work")).fileInfo.isEmpty())
        raw.put("status", "failed")
        assertTrue(requireNotNull(chatMediaResult(item, "/work")).files.isEmpty())
    }

    @Test fun malformedMediaNumbersAndUntrustedMarksCannotInventDimensionsOrACharge() {
        fun result(cost: Map<String, Any>) = requireNotNull(chatMediaResult(tool("media", "{}", mapOf(
            "dsh-go/media" to mapOf(
                "items" to listOf(
                    mapOf("path" to "v.mp4", "width" to 2.5, "height" to -1, "duration" to 79.9),
                    mapOf("path" to "bad.mp4", "width" to "100", "height" to Long.MAX_VALUE, "duration" to Double.NaN),
                ),
                "cost" to cost, "provenance" to mapOf("visibleMark" to true, "c2pa" to "true", "implicitLabel" to 1),
            ),
        )), "/work"))
        val card = result(mapOf("estimate" to 0, "currency" to "USD"))
        assertEquals(ChatMediaCost(0.0, "USD"), card.cost)
        assertEquals(ChatMediaProvenance(visibleMark = true), card.provenance)
        assertEquals(ChatMediaFile(duration = 79.9), card.fileInfo["v.mp4"])
        assertEquals(ChatMediaFile(), card.fileInfo["bad.mp4"])
        for (amount in listOf(Double.POSITIVE_INFINITY, -0.1, "2", false)) {
            assertNull(result(mapOf("estimate" to amount)).cost)
        }
        assertNull(result(mapOf("estimate" to 5, "currency" to "USD\nText")).cost)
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

    @Test fun largeFullFileDiffSplitsIntoNumberedContextHunks() {
        val original = (1..1000).map { "line $it" }
        val updated = original.toMutableList().apply {
            this[119] = "line 120 updated"
            add(120, "line 120 extra")
            removeAt(850) // original line 850 (shifted by +1)
        }
        val meta = mapOf(
            "fullFile" to true,
            "diffs" to listOf(
                mapOf(
                    "path" to "src/Big.kt",
                    "oldText" to original.joinToString("\n"),
                    "newText" to updated.joinToString("\n"),
                ),
            ),
        )
        val change = chatFileChanges(tool("edit", "{}", meta)).single()
        assertEquals("src/Big.kt", change.path)
        assertEquals(2, change.added)
        assertEquals(2, change.removed)
        assertEquals(2, change.hunks.size)
        assertEquals(117 to 117, change.hunks[0].oldStart to change.hunks[0].newStart)
        assertEquals(847 to 848, change.hunks[1].oldStart to change.hunks[1].newStart)
        val patch = requireNotNull(change.unifiedPatch())
        assertTrue(patch.contains("@@ -117,7 +117,8 @@"))
        assertTrue(patch.contains("@@ -847,7 +848,6 @@"))
    }

    @Test fun antigravityPascalCaseMultiEditProducesFileChanges() {
        val args = """{"Path":"src/Foo.kt","Edits":[{"Target":"a","Replacement":"b\nc"},{"Target":"x","Replacement":"y"}]}"""
        val change = chatFileChanges(tool("edit", args)).single()
        assertEquals("src/Foo.kt", change.path)
        assertEquals(3, change.added)
        assertEquals(2, change.removed)
        assertEquals(2, change.hunks.size)
    }

    @Test fun openTurnFoldsEditsIntoSingleTurnChangesRow() {
        fun edit(seq: Int, path: String) = ToolChatItem(
            "e$seq",
            "edit",
            """{"file_path":"$path","old_string":"a","new_string":"b"}""",
            ToolStatus.SUCCEEDED,
            seq = seq,
        )
        val items = listOf(edit(2, "a.kt"), edit(3, "b.kt"))
        val turns = sessionTurnsOf(listOf(Event(Kind.Start, 1, 1, 1)))
        val rows = timelineRows(items, chatTimelineKeys(items), turns, running = true, foldCompleted = true, expanded = emptySet())
        assertEquals(1, rows.rows.count { it.changes != null })
        assertEquals(2, rows.rows.count { it.groupedEdit })
    }

    @Test fun timelineRowTopGapFollowsThemeTurnAndInTurnSpacing() {
        val user1 = UserChatItem(1, 0, "first", emptyList(), emptyList())
        val user2 = UserChatItem(2, 0, "second", emptyList(), emptyList())
        val assistant = AssistantChatItem("a1", "reply", "", 1)
        val t1 = tool("read", "{}")
        val t2 = tool("grep", "{}")

        val rHistory = TimelineRow("history", -1)
        val rUser1 = TimelineRow("u1", 0)
        val rUser2 = TimelineRow("u2", 1)
        val rAssistant = TimelineRow("a1", 2)
        val rTool1 = TimelineRow("t1", 3)
        val rTool2 = TimelineRow("t2", 4)
        val rChanges = TimelineRow("changes", 5, changes = listOf(t1))

        val defaultShapes = ThemeShapeSpec()
        assertEquals(0f, timelineRowTopGapDp(rUser1, user1, null, null, defaultShapes))
        assertEquals(0f, timelineRowTopGapDp(rUser1, user1, rHistory, null, defaultShapes))
        assertEquals(8f, timelineRowTopGapDp(rUser2, user2, rUser1, user1, defaultShapes))
        assertEquals(24f, timelineRowTopGapDp(rUser1, user1, rAssistant, assistant, defaultShapes))
        assertEquals(0f, timelineRowTopGapDp(rTool2, t2, rTool1, t1, defaultShapes))
        assertEquals(12f, timelineRowTopGapDp(rChanges, t1, rAssistant, assistant, defaultShapes))
        assertEquals(8f, timelineRowTopGapDp(rAssistant, assistant, rUser1, user1, defaultShapes))

        assertEquals(30f, timelineRowTopGapDp(rUser1, user1, rAssistant, assistant, ThemePack.PAPER.shapes))
        assertEquals(20f, timelineRowTopGapDp(rUser1, user1, rAssistant, assistant, ThemePack.TERMINAL_NOIR.shapes))
        assertEquals(6f, timelineRowTopGapDp(rUser2, user2, rUser1, user1, ThemePack.TERMINAL_NOIR.shapes))
    }

    @Test fun toolArgumentsAndResultsShareIndentationAndKeepUnformattedInputIntact() {
        assertEquals("{\n  \"k\": \"v\"\n}", formatToolArguments("""{"k":"v"}"""))
        assertEquals("", formatToolArguments("{}"))
        assertEquals("[\n  1,\n  2\n]", prettyJsonPayload("[1,2]"))
        assertNull(prettyJsonPayload("plain text"))
        val nested = """{"items":["one"]}"""
        val expected = "{\n  \"items\": [\n    \"one\"\n  ]\n}"
        assertEquals(expected, formatToolArguments(nested))
        assertEquals(expected, prettyJsonPayload(nested))
        for (raw in listOf("$nested trailing text", "$nested$nested", "[" + " ".repeat(65_536) + "]")) {
            assertEquals(raw, formatToolArguments(raw))
            assertNull(prettyJsonPayload(raw))
        }
    }

    @Test fun unifiedToolHelpersNormalizeAliasesAndReportDeniedProcess() {
        val readAlias = ToolChatItem("r", "Read", """{"path":"src/App.kt"}""", ToolStatus.SUCCEEDED)
        assertTrue(ToolOutput(readAlias).code)
        val grepAlias = ToolChatItem("g", "Grep", "{}", ToolStatus.SUCCEEDED,
            resultParts = listOf(TextPart("match\n(Incomplete result: ripgrep reported an error for part of this search in /tmp)")))
        assertTrue(ToolOutput(grepAlias).incomplete)
        val patch = ToolChatItem("p", "apply_patch",
            """{"input":"*** Begin Patch\n*** Update File: a/One.kt\n*** Update File: b/Two.kt\n*** End Patch"}""",
            ToolStatus.SUCCEEDED)
        assertTrue(ToolOutput(patch).code)
        assertEquals("One.kt +1", chatToolSummary(patch).detail)
        val mcp = ToolChatItem("m", "mcp__docs__lookup", "{}", ToolStatus.SUCCEEDED)
        assertEquals("docs", chatToolSummary(mcp).detail)

        val en = L10n.forTag("en")
        val grouped = toolGroupLabel(listOf(
            readAlias,
            ToolChatItem("d", "Bash", """{"command":"pwd"}""", ToolStatus.SUCCEEDED),
        ), en)
        assertTrue(grouped.text.contains(en.activitySummaryReadFiles(1L)))
        assertTrue(grouped.text.contains(en.activitySummaryCommands(1L)))

        val denied = ToolChatItem("x", "Bash", """{"command":"rm"}""", ToolStatus.DENIED)
        val proc = TimelineDisclosure.Process(tools = 1, messages = 0, thoughts = 0, calls = listOf(denied))
        assertEquals(1, processLabel(proc, buildChatTimelineLabels(en)).failures)
    }

    private fun tool(name: String, arguments: String, meta: Any? = null): ToolChatItem = ToolChatItem(
        callId = "call-$name",
        name = name,
        arguments = arguments,
        status = ToolStatus.SUCCEEDED,
        meta = meta,
    )
}

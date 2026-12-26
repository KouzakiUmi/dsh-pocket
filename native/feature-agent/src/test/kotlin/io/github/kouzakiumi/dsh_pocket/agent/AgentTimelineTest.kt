package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImagePart
import io.github.kouzakiumi.dsh_pocket.nativeclient.NoticeChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentTimelineTest {
    private val timeline = AgentTimeline()

    private fun apply(vararg events: String) =
        timeline.apply(events.map { Json.parseToJsonElement(it).jsonObject })

    @Test fun teamProjectsDirectContinuableMembersAndPreservesLegacyRosterPhases() {
        fun parse(raw: String) = checkNotNull(teamBoard("root", Json.parseToJsonElement(raw).jsonObject))
        val board = parse("""{"agentTeam":{"enabled":true,"tasks":[
            {"id":"one","status":"pending","blockedBy":["other"],"writeScopeWarnings":["src"]},
            {"id":"removed","status":"deleted"}]},
            "subagentCatalog":[{"id":"child","name":"reviewer","mode":"continuable"},
            {"id":"child","mode":"continuable"},{"id":"one","mode":"one-shot"},{"id":"ext","mode":"external"}]}""")
        assertEquals(listOf("root", "child"), board.members.map { it.id })
        assertEquals("reviewer", board.members.last().name)
        assertEquals(listOf("other"), board.tasks.single().dependencies)
        assertEquals(listOf("src"), board.tasks.single().warnings)
        val legacy = parse("""{"agentTeam":{"members":[{"id":"old","phase":"failed"}]},
            "subagentCatalog":[{"id":"new","mode":"continuable"}]}""")
        assertEquals("failed", legacy.members.single().phase)
        val request = teamInboxPayload(board.lead, board.members.last()).getValue("args").jsonObject.getValue("request").jsonObject
        assertFalse(request.containsKey("assistantStream"))
        assertEquals("root", request.getValue("address").jsonObject.text("parentSessionId"))
        assertEquals("child", request.getValue("address").jsonObject.text("childSessionId"))
    }

    @Test fun teamInboxRejectsTheWrongParentAndFiltersOrdinaryPrompts() {
        val frame = Json.parseToJsonElement("""{"type":"snapshot","header":{"id":"child","origin":"subagent","parentSession":"root"},
            "records":[{"event":{"seq":1,"type":"user/message","data":{"role":"user","source":{"kind":"user"},
            "content":[{"type":"text","text":"private"}]}}},
            {"event":{"seq":2,"type":"user/message","data":{"role":"user","source":{"kind":"agent-message"},
            "content":[{"type":"text","text":"not a team message"}]}}},
            {"event":{"seq":3,"type":"user/message","time":42,"data":{"role":"user",
            "source":{"kind":"agent-message","senderSessionId":"root"},
            "content":[{"type":"text","text":"Team message from lead:"},{"type":"text","text":"review"}]}}}]}""").jsonObject
        assertTrue(runCatching { teamSnapshot("other", "child", frame) }.isFailure)
        assertTrue(runCatching { teamSnapshot("root", "other", frame) }.isFailure)
        assertEquals(TeamMessage("child", "root", "lead", 42, "review"),
            teamMessages(teamSnapshot("root", "child", frame)).single())
    }

    @Test fun onlyOneOrdinaryQuestionCanBeAnsweredInTheComposer() {
        fun prompt(id: String = "q", extra: String = "") =
            """{"type":"question.request","request":{"requestId":"$id","questions":[{"question":"Which?"$extra}]}}"""
        apply(prompt())
        assertEquals("q", timeline.snapshot().composerQuestion?.requestId)
        apply(prompt("second"))
        assertEquals(null, timeline.snapshot().composerQuestion)
        apply("""{"type":"question.settled","requestId":"second"}""",
            """{"type":"permission.request","request":{"requestId":"r","toolName":"shell"}}""")
        assertEquals(null, timeline.snapshot().composerQuestion)
        for (extra in listOf(
            ""","purpose":"auth"""",
            ""","secret":true""",
            ""","link":"https://example.com"""",
            ""","intent":{"kind":"plan-review"}""",
            ""","hideCustomInput":true""",
            """},{"question":"Another?"""",
        )) {
            timeline.reset()
            apply(prompt(extra = extra))
            assertEquals(extra, null, timeline.snapshot().composerQuestion)
        }
    }

    @Test fun deltasBecomeOneReplyThatTheFinalMessageReplaces() {
        apply(
            """{"type":"user.message","id":"m1","text":"hi"}""",
            """{"type":"assistant.delta","attemptId":"a","delta":{"kind":"reasoning","text":"think"}}""",
            """{"type":"assistant.delta","attemptId":"a","delta":{"kind":"text","text":"he"}}""",
            """{"type":"assistant.delta","attemptId":"a","delta":{"kind":"text","text":"llo"}}""",
        )
        var view = timeline.snapshot()
        assertTrue(view.running)
        val draft = view.items[1] as AssistantChatItem
        assertEquals("hello" to "think", draft.text to draft.reasoning)
        val key = draft.key
        apply(
            """{"type":"assistant.message","attemptId":"a","blocks":[{"type":"text","text":"Hello."}]}""",
            """{"type":"turn.end","reason":{"kind":"completed"}}""",
        )
        view = timeline.snapshot()
        val reply = view.items[1] as AssistantChatItem
        assertEquals(Triple("Hello.", key, false), Triple(reply.text, reply.key, reply.streaming))
        assertEquals("hi", (view.items[0] as UserChatItem).text)
        assertFalse(view.running)
    }

    @Test fun registeredImagesStayWithTheirUserReplyOrTool() {
        apply(
            """{"type":"user.message","id":"u","images":[{"id":"a.png","width":64},{"id":"file:///private"}]}""",
            """{"type":"user.message","id":"u","text":"replayed"}""",
            """{"type":"assistant.message","attemptId":"a","images":[{"id":"b","name":"output.png"}]}""",
            """{"type":"tool.call","callId":"c","name":"view_image"}""",
            """{"type":"tool.result","callId":"c","text":"done","images":[{"id":"../x"},{"id":"https://x"},{"id":"d"}]}""",
        )
        val (user, reply, tool) = timeline.snapshot().items
        assertEquals(64, (user as UserChatItem).images.single().width)
        assertEquals("output.png", (reply as AssistantChatItem).images.single().name)
        assertEquals("done", (tool as ToolChatItem).resultText)
        assertEquals("d", tool.resultParts.filterIsInstance<ImagePart>().single().attachment.attachmentId)
    }

    @Test fun aReplayedUserMessageKeepsOneRow() {
        val message = """{"type":"user.message","id":"m1","text":"hi"}"""
        apply(message, message)
        assertEquals(1, timeline.snapshot().items.size)
    }

    @Test fun toolsWaitForPermissionAndShowTheirResult() {
        apply(
            """{"type":"tool.call","callId":"c","name":"shell","argsJson":"{\"command\":\"ls\"}"}""",
            """{"type":"permission.request","request":{"requestId":"r","callId":"c","toolName":"shell",
                "input":{"command":"ls"},"options":[{"id":"o","kind":"allow-once","label":"Yes"}]}}""",
        )
        var view = timeline.snapshot()
        assertEquals(ToolStatus.AWAITING_APPROVAL, (view.items.single() as ToolChatItem).status)
        assertEquals("ls", view.permissions.single().detail)
        apply("""{"type":"permission.settled","requestId":"r","outcome":"allowed"}""")
        assertEquals(ToolStatus.RUNNING, (timeline.snapshot().items.single() as ToolChatItem).status)
        apply("""{"type":"tool.result","callId":"c","text":"a.txt","isError":false}""")
        view = timeline.snapshot()
        val tool = view.items.single() as ToolChatItem
        assertEquals(ToolStatus.SUCCEEDED to "a.txt", tool.status to tool.resultText)
        assertTrue(view.permissions.isEmpty())
    }

    @Test fun subagentOutputStaysOutOfTheMainConversation() {
        apply(
            """{"type":"assistant.delta","attemptId":"s","parentCallId":"task","delta":{"kind":"text","text":"inner"}}""",
            """{"type":"tool.call","callId":"c","name":"read","parentCallId":"task"}""",
        )
        assertTrue(timeline.snapshot().items.isEmpty())
    }

    @Test fun anInterruptedTurnLeavesANoticeAndAResetClearsAll() {
        apply(
            """{"type":"assistant.delta","attemptId":"a","delta":{"kind":"text","text":"half"}}""",
            """{"type":"turn.end","reason":{"kind":"aborted"}}""",
        )
        val view = timeline.snapshot()
        assertTrue((view.items[0] as AssistantChatItem).interrupted)
        assertEquals("aborted", (view.items[1] as NoticeChatItem).kind)
        apply("""{"type":"session.reset"}""")
        assertEquals(AgentTimelineSnapshot(), timeline.snapshot())
    }

    @Test fun secretQuestionsAreMarkedUntilSettled() {
        apply(
            """{"type":"question.request","request":{"requestId":"q",
                "questions":[{"question":"Key?","secret":true,"hideCustomInput":false}]}}""",
        )
        assertTrue(timeline.snapshot().questions.single().secret)
        apply("""{"type":"question.settled","requestId":"q"}""")
        assertTrue(timeline.snapshot().questions.isEmpty())
    }

    @Test fun onlyUnderstoodGrantsAreOfferedAndRefusalIsAlwaysThere() {
        fun request(vararg kinds: String) = AgentPermissionRequest(
            "r",
            "t",
            null,
            kinds.map { AgentPermissionChoice("id-$it", it, null) },
        )
        assertEquals(listOf("allow-once", "reject"), permissionChoices(request()).map { it.first.wire })
        assertEquals(
            listOf("allow-always" to "id-allow-always", "reject" to null),
            permissionChoices(request("allow-always", "allow-everything")).map { it.first.wire to it.second },
        )
    }
}

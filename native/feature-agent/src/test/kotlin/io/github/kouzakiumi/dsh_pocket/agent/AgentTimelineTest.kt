package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.chat.AgentShellInput
import io.github.kouzakiumi.dsh_pocket.chat.chatPanelTarget
import io.github.kouzakiumi.dsh_pocket.chat.chatToolSummary
import io.github.kouzakiumi.dsh_pocket.chat.needsAgentAuthentication
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption

import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImagePart
import io.github.kouzakiumi.dsh_pocket.nativeclient.NoticeChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentTimelineTest {
    @Test fun panelSettlesByDistanceUnlessTheLastFlingGivesAnExplicitDirection() {
        assertFalse(chatPanelTarget(.12f, 0f))
        assertTrue(chatPanelTarget(.31f, 0f))
        assertTrue(chatPanelTarget(.1f, 480f))
        assertFalse(chatPanelTarget(.9f, -680f))
        assertTrue(chatPanelTarget(.34f, -60f))
        assertFalse(chatPanelTarget(.02f, 700f))
        assertFalse(chatPanelTarget(.69f, 0f, opened = true))
        assertTrue(chatPanelTarget(.86f, -40f, opened = true))
        assertTrue(chatPanelTarget(.9f, -40f))
    }

    @Test fun shortThumbSwipesHaveTheSameTravelAndSpeedRulesInBothDirections() {
        for (extent in listOf(260f, 320f, 360f)) {
            fun checkMotion(dp: Float, speed: Float, switches: Boolean) {
                val travel = dp / extent
                assertEquals(switches, chatPanelTarget(travel, speed, opened = false, extentDp = extent))
                assertEquals(!switches, chatPanelTarget(1f - travel, -speed, opened = true, extentDp = extent))
            }
            checkMotion(52f, 52f / .375f, true)
            checkMotion(48f, 50f, true)
            checkMotion(48f, 0f, false)
            checkMotion(58f, 0f, true)
            checkMotion(12f, 700f, false)
            checkMotion(90f, -500f, false)
        }
    }

    @Test fun persistentRulesNeverLoseTheBackendScopeOrImplyFullSessionApproval() {
        for (lang in listOf("en", "zh")) {
            val s = L10n.forTag(lang)
            for (label in listOf(null, "", "Always", "Allow always: ", "始终允许")) {
                assertEquals(s.chatAllowSimilar, formatAllowAlwaysLabel(s, label))
            }
            for (label in listOf("Always allow: git status", "始终允许 · git status", "总是允许：git status", "git status")) {
                assertEquals(s.chatAllowSimilarRule("git status"), formatAllowAlwaysLabel(s, label))
            }
        }
    }

    @Test fun teamControlCutsRetireQueriesWithoutTurningColdHostsIntoEmptyTeams() {
        val state = TeamProjection("lead")
        val members = setOf("lead", "a")
        fun applyFrame(raw: String) = state.update(Json.parseToJsonElement(raw).jsonObject, members)
        fun size() = teamBoard("lead", state.values)?.members?.size
        val initial = state.beginRead()
        val empty = io.github.kouzakiumi.dsh_pocket.core.protocol.SessionProjections.empty
        val cold = """{"type":"baseline","value":{"projections":{}}}"""
        val resident = """{"type":"baseline","value":{"projections":{"lead":{"asOfSeq":0,
            "values":{"agentTeam":{"members":[{"id":"lead"}]}}}}}}"""
        val delta = """{"type":"projection","sessionId":"lead","seq":2,"key":"agentTeam",
            "value":{"members":[{"id":"lead"},{"id":"a"}]}}"""
        assertEquals(TeamProjection.Action.NONE, applyFrame(delta))
        assertEquals(TeamProjection.Action.DIRECTORY, applyFrame(resident))
        assertFalse(state.seed(initial, empty.copy(asOfSeq = 80)))
        assertEquals(1, size())
        assertEquals(TeamProjection.Action.SEED, applyFrame(cold))
        val held = state.beginRead()
        assertEquals(1, size())
        assertEquals(TeamProjection.Action.BOARD, applyFrame(delta))
        assertTrue(state.seed(held, empty.copy(asOfSeq = 1)))
        assertEquals(2, size())
        assertEquals(TeamProjection.Action.NONE, applyFrame(delta))
        assertEquals(TeamProjection.Action.SEED, applyFrame(cold))
        val prior = state.beginRead()
        assertEquals(TeamProjection.Action.DIRECTORY, applyFrame(resident))
        assertFalse(state.seed(prior, null))
        assertEquals(1, size())
        applyFrame("""{"type":"projection","sessionId":"lead","seq":3,
            "changes":[{"key":"agentTeam","val":null}]}""")
        assertEquals(null, size())
        assertTrue(state.ready)
    }

    @Test fun unrelatedProjectionsAndTaskEditsDoNotReopenInboxes() {
        val state = TeamProjection("lead")
        fun update(raw: String) = state.update(Json.parseToJsonElement(raw).jsonObject, setOf("lead", "a"))
        update("""{"type":"baseline","value":{"projections":{"lead":{"asOfSeq":0,
            "values":{"agentTeam":{"enabled":true},"subagentCatalog":[{"id":"a","mode":"continuable"}]}}}}}""")
        val first = checkNotNull(teamBoard("lead", state.values))
        assertEquals(TeamProjection.Action.NONE, update("""{"sessionId":"other","seq":100,"key":"running","value":true}"""))
        assertEquals(TeamProjection.Action.DIRECTORY, update("""{"sessionId":"a","seq":100,"key":"inbox","value":{}}"""))
        assertEquals(TeamProjection.Action.BOARD, update("""{"sessionId":"lead","seq":2,"changes":[
            {"key":"agentTeam","val":{"enabled":true,"tasks":[{"id":"t","subject":"added"}]}}]}"""))
        val tasks = checkNotNull(teamBoard("lead", state.values))
        assertEquals("added", tasks.tasks.single().subject)
        assertEquals(first.mailboxes(), tasks.mailboxes())
        val changed = tasks.copy(members = tasks.members.map { it.copy(updatedAt = java.time.Instant.EPOCH) })
        assertFalse(first.mailboxes() == changed.mailboxes())
        val active = tasks.copy(members = tasks.members.map { it.copy(running = true) })
        assertFalse(first.mailboxes() == active.mailboxes())
        val foreign = io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary("a",
            java.time.Instant.EPOCH, true, false, true, parentSessionId = "other", origin = "subagent")
        assertEquals(listOf("lead"), teamBoard("lead", state.values, mapOf("a" to foreign))?.members?.map { it.id })
    }

    @Test fun lineageKeepsCatalogOrderThenUnlistedChildrenWithoutCrossingParents() {
        fun row(id: String, parent: String?, time: Long, json: String = "{}") =
            io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary(id, java.time.Instant.ofEpochMilli(time),
                running = true, blank = false, agentAvailable = true,
                parentSessionId = parent, origin = parent?.let { "subagent" },
                projections = io.github.kouzakiumi.dsh_pocket.core.protocol.SessionProjections(
                    0, kotlinx.serialization.json.Json.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject))
        val root = row("root", null, 0, """{"subagentCatalog":[
            {"id":"external","mode":"external"},{"id":"child","label":"first"},{"id":"child"},
            {"id":"foreign"},{"id":"main"},{"id":"root"}]}""")
        val all = listOf(root,
            row("later", "root", 7), row("older", "root", 6), row("child", "root", 20,
                """{"subagent":{"mode":"one-shot","label":"other"},"subagentCatalog":[{"id":"root"}],
                    "modelSelection":{"lastUsed":{"provider":"old","model":"t"},"next":{"provider":"new","model":"t"}}}"""),
            row("grandchild", "child", 8), row("foreign", "other", 1), row("main", null, 2))
        val nodes = subagentLineage("root", all)
        assertEquals(listOf("external", "child", "grandchild", "older", "later"), nodes.map { it.id })
        assertEquals(HeaderAgents(false, 4, 3), headerAgents("root", all))
        val disabled = row("root", null, 0, """{"agentTeam":{"enabled":false}}""")
        assertEquals(HeaderAgents(false, 0, 0), headerAgents("root", listOf(disabled)))
        val team = row("root", null, 0, """{"agentTeam":{"enabled":true},"subagentCatalog":[
            {"id":"child","mode":"continuable"},{"id":"once","mode":"one-shot"}]}""")
        assertEquals(HeaderAgents(true, 1, 1), headerAgents("root", listOf(team, row("child", "root", 6))))
        assertEquals("external", nodes.first().mode)
        assertEquals(false, nodes.first().running)
        assertEquals("one-shot", nodes[1].mode)
        assertEquals("first", nodes[1].label)
        assertEquals("old · t", nodes[1].modelLabel(null))
        val member = row("child", "root", 7, """{"subagent":{"mode":"continuable"},
            "modelSelection":{"next":{"provider":"new","model":"t"}}}""")
        val board = checkNotNull(teamBoard("root", checkNotNull(team.projections).values, mapOf("child" to member)))
        val address = checkNotNull(board.address(board.members.single { it.id == "child" }))
        assertEquals("new · t", address.modelLabel(null))
        assertEquals(1, nodes[2].depth)
        assertEquals("child", nodes[2].parent)
        assertEquals(nodes[1], nodes.visited(nodes[1].copy(running = false)))
        assertEquals(null, nodes.visited(nodes[0]))
        assertEquals(null, nodes.visited(nodes[1].copy(parent = "foreign")))
        assertEquals(null, nodes.visited(nodes[1].copy(mode = "continuable")))
        assertEquals(null, (nodes + nodes[1]).visited(nodes[1]))
        assertEquals(emptyList<SubagentNode>(), subagentLineage("child", listOf(root)))
    }

    private val timeline = AgentTimeline()

    private fun apply(vararg events: String) =
        timeline.apply(events.map { Json.parseToJsonElement(it).jsonObject })

    @Test fun draftEditingRequiresOwnTextEvenIfTheHostLostAnImageReference() {
        apply("""{"type":"user.message","text":"ok","blocks":[{"type":"text","text":"ok"}]}""",
            """{"type":"user.message","text":"other","sender":"Other"}""",
            """{"type":"user.message","text":"peer","id":"peer-1"}""",
            """{"type":"user.message","text":"image","images":[{"id":"/unresolved"}]}""",
            """{"type":"user.message","text":"photo","blocks":[{"type":"image"}]}""",
            """{"type":"user.message","text":"old file","files":[{"name":"file.txt"}]}""")
        val prompts = timeline.snapshot().items.filterIsInstance<UserChatItem>()
        assertEquals(listOf("ok"), prompts.filter { it.canRestoreText }.map { it.text })
    }

    @Test fun startupDetailsDoNotStartATurnOrTakeTheEmptyEditorsWorkspacePicker() {
        apply("""{"type":"session.ready","startupInfo":"Pi startup"}""")
        val chat = timeline.snapshot()
        assertTrue(chat.items.isEmpty())
        assertFalse(chat.running)
        assertEquals("Pi startup", chat.startupInfo)
        apply("""{"type":"session.ready","startupInfo":"pi v1.10.0\r\n---\n\n"}""")
        assertEquals("pi v1.10.0", timeline.snapshot().startupInfo)
        apply("""{"type":"session.ready","startupInfo":"Pi\n---\nDetails---"}""")
        assertEquals("Pi\n---\nDetails---", timeline.snapshot().startupInfo)
        apply("""{"type":"session.reset"}""")
        assertEquals(null, timeline.snapshot().startupInfo)
    }

    @Test fun onlyTheImmediateUnkeyedEchoOfATurnErrorIsHiddenAcrossBatches() {
        val start = """{"type":"turn.start"}"""
        val end = """{"type":"turn.end","reason":{"kind":"error","message":"401"}}"""
        val echo = """{"type":"notice","level":"error","text":"401"}"""
        fun errors() = timeline.snapshot().items.filterIsInstance<NoticeChatItem>().map { it.text }
        apply(start, end)
        assertEquals(listOf("401"), errors())
        apply(echo, start, end, echo)
        assertEquals(listOf("401", "401"), errors())
        apply(echo, echo)
        assertEquals(4, errors().size)
        apply(start, end, echo.replace("401", "403"))
        assertEquals(listOf("401", "403"), errors().takeLast(2))
        apply(start, end, start, echo)
        assertEquals(8, errors().size)
        apply(end, """{"type":"notice","level":"error","text":"401","turn":99}""")
        apply(end, """{"type":"notice","level":"error","text":"401","key":"account"}""")
        assertEquals(12, errors().size)
        apply(end)
        timeline.reset()
        apply(echo)
        assertEquals(listOf("401"), errors())
    }

    @Test fun onlyTheExactPiSmallSessionResultIsInformationalAcrossEchoes() {
        val raw = "Internal error: pi compact failed: Nothing to compact (session too small)"
        val s = L10n.forTag("zh")
        fun result(backend: String, message: String): AgentTimelineSnapshot {
            val log = AgentTimeline(strings = s)
            fun push(event: String) = log.apply(listOf(Json.parseToJsonElement(event).jsonObject), backend)
            push("""{"type":"turn.start"}""")
            push("""{"type":"turn.end","reason":{"kind":"error","message":"$message"}}""")
            push("""{"type":"notice","level":"error","text":"$message"}""")
            return log.snapshot()
        }
        val pi = result("acp:pi", raw)
        val item = pi.items.single() as NoticeChatItem
        assertEquals("info", item.kind)
        assertEquals(s.chatCommandNothingToCompact, item.text)
        assertEquals("completed", pi.turns.single().reason)
        assertFalse(pi.running)
        for (other in listOf(result("acp:pi", "$raw. Failed to save"), result("acp:other", raw))) {
            assertEquals("error", (other.items.single() as NoticeChatItem).kind)
            assertEquals("error", other.turns.single().reason)
        }
    }

    @Test fun onlyExactAcpAuthenticationErrorsGetLocalizedRecoveryAcrossReplayedBatches() {
        val templates = listOf(
            "Authentication is required. Use /login, then submit your message again.",
            "需要登录。请使用 /login，之后自行重新提交消息。",
            "The agent requires authentication. Sign in outside this session using its CLI, then open it again.",
            "agent 要求先登录。请在外部终端使用 agent 的 CLI 登录，然后重新打开会话。",
        )
        for (raw in templates) {
            for (locale in L10nLocale.entries) {
                val s = L10n.of(locale)
                assertEquals(s.agentAuthenticationFailure, agentFailureText(raw, s))
                assertFalse("/login" in s.agentAuthenticationFailure)
                assertEquals("401 $raw", agentFailureText("401 $raw", s))
            }
            apply("""{"type":"turn.start"}""", """{"type":"turn.end","reason":{"kind":"error","message":"$raw"}}""")
            apply("""{"type":"notice","level":"error","text":"$raw"}""")
            assertFalse(NoticeChatItem(2, "info", raw).needsAgentAuthentication)
        }
        val errors = timeline.snapshot().items.filterIsInstance<NoticeChatItem>()
        assertEquals(templates, errors.map { it.text })
        assertTrue(errors.all { it.needsAgentAuthentication })
        assertFalse(NoticeChatItem(3, "error", "401").needsAgentAuthentication)
        assertFalse(NoticeChatItem(4, "error", templates.first() + "\nmore info").needsAgentAuthentication)
    }

    @Test fun modelLabelsUseConfirmedProvidersAndKeepArbitraryAcpIdentifiersIntact() {
        val caps = io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCapabilities.fromJson(
            Json.parseToJsonElement("""{"models":{"options":[
                {"id":"same","label":"Display","provider":"Channel"},
                {"id":"a/id","label":"Common"}
            ]}}"""))
        val chat = AgentChat("acp:custom", capabilities = caps)
        assertEquals("Channel · Display", chat.modelRoute("same", "fallback"))
        assertEquals("Child · same", chat.modelRoute("same", "fallback", "Child"))
        assertEquals("Common", chat.modelRoute("a/id", null))
        assertEquals("vendor/path", chat.modelRoute("vendor/path", null))
        assertEquals("a · Common", chat.copy(backendId = "acp:pi").modelRoute("a/id", null))
        assertEquals("a · Common", chat.copy(backendId = "acp:dsh").modelRoute("a/id", null))
    }

    @Test fun laneUsesItsOwnProviderAndDropsItWhenTheModelChanges() {
        apply("""{"type":"subagent.start","agentId":"worker","parentCallId":"child","model":"m","provider":"own"}""")
        fun lane() = timeline.snapshot().lanes.single()
        assertEquals("own", lane().provider)
        apply("""{"type":"assistant.message","attemptId":"m1","parentCallId":"child","model":"new","provider":"worker-route"}""",
            """{"type":"assistant.message","attemptId":"m2","parentCallId":"child","model":"<synthetic>"}""")
        assertEquals("worker-route", lane().provider)
        assertEquals("new", lane().model)
        apply("""{"type":"assistant.message","attemptId":"m3","parentCallId":"child","model":"other"}""")
        assertEquals(null, lane().provider)
        assertEquals("other", lane().modelRoute("codex"))
        apply("""{"type":"model.changed","parentCallId":"child","model":"other","provider":"child-only"}""")
        assertEquals("child-only · other", lane().modelRoute("codex"))
        apply("""{"type":"model.changed","parentCallId":"child","model":"other"}""")
        assertEquals("other", lane().modelRoute("codex"))
        assertEquals("org · org/model", lane().copy(model = "org/org/model").modelRoute("acp:pi"))
    }

    @Test fun piRoutePreservesNestedNamesAndOnlyRemovesAnExactRepeatedProvider() {
        val caps = io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCapabilities.fromJson(
            Json.parseToJsonElement("""{"models":{"current":"lab/model-a","options":[
                {"id":"lab/model-a","label":"model-a (lab)"},
                {"id":"lab/lab/model-b","label":"lab/model-b (lab)"},
                {"id":"lab/preview","label":"Model C (Preview)"},
                {"id":"lab/org/m","label":"Twin (lab)"},
                {"id":"lab/alt/m","label":"Twin (lab)"}
            ]}}"""))
        val chat = AgentChat("acp:pi", capabilities = caps, channelName = "Other")
        assertEquals("lab", chat.modelChannel(emptyList()))
        assertEquals("lab · model-a", chat.modelRoute(caps.model, "Other"))
        assertEquals("lab · lab/model-b", chat.modelRoute("lab/lab/model-b", null))
        assertEquals("lab · Model C (Preview)", chat.modelRoute("lab/preview", null))
        assertEquals("lab · Twin (org/m)", chat.modelRoute("lab/org/m", null))
        assertEquals("lab · Twin (alt/m)", chat.modelRoute("lab/alt/m", null))
        assertEquals("dsh-go-relay · org/model-v1", chat.modelRoute("dsh-go-relay/org/model-v1", null))
        assertEquals(null, chat.copy(capabilities = caps.copy(model = null)).modelChannel(emptyList()))
    }

    @Test fun codexValidationWarningsAreSuppressedOnlyForNewerStableReleasesOnReplayAndLive() {
        val drift = """{"type":"notice","key":"codex-drift","level":"warning","text":"version"}"""
        apply("""{"type":"session.ready","backendVersion":"0.179.0"}""", drift)
        assertTrue(timeline.snapshot().items.isEmpty())
        apply(drift, """{"type":"notice","key":"codex-bwrap","level":"warning","text":"sandbox"}""",
            """{"type":"notice","key":"codex-drift","level":"error","text":"failed"}""")
        assertEquals(listOf("sandbox", "failed"), timeline.snapshot().items.filterIsInstance<NoticeChatItem>().map { it.text })
        for (version in listOf("0.176.0", "0.177.5", "0.179.0-alpha.1", "unknown", "1.0.0")) {
            timeline.reset()
            apply("""{"type":"session.ready","backendVersion":"$version"}""", drift)
            assertEquals("version", (timeline.snapshot().items.single() as NoticeChatItem).text)
        }
        apply("""{"type":"session.ready","backendVersion":"0.180.1"}""", """{"type":"session.reset"}""", drift)
        assertEquals("version", (timeline.snapshot().items.single() as NoticeChatItem).text)
    }

    @Test fun stalledModelNoticeDropsTheKeyboardShortcutAndExpiresOnProgress() {
        val stall = """{"type":"notice","key":"codex-model-stalled","level":"warning","text":"模型长时间无响应，可按 Esc 中断"}"""
        apply("""{"type":"turn.start"}""", stall)
        val first = timeline.snapshot().items.single() as NoticeChatItem
        assertEquals("模型长时间无响应", first.text)
        apply("""{"type":"notice","key":"codex-model-stalled","level":"warning","text":"Waiting; press Esc to interrupt"}""")
        val second = timeline.snapshot().items.single() as NoticeChatItem
        assertEquals(first.seq, second.seq)
        assertEquals("Waiting", second.text)
        assertTrue(timeline.snapshot().stall === second)
        assertTrue(timeline.snapshot().stall !== first)
        val lane = AgentTimeline(lane = true)
        lane.apply(listOf(Json.parseToJsonElement(stall).jsonObject))
        assertTrue(lane.snapshot().stall == null)
        apply("""{"type":"assistant.delta","attemptId":"a","delta":{"kind":"text","text":"ok"}}""")
        assertTrue(timeline.snapshot().items.none { it is NoticeChatItem })
        assertTrue(timeline.snapshot().stall == null)
        timeline.reset()
        apply(stall, """{"type":"turn.end","reason":{"kind":"completed"}}""", stall,
            """{"type":"session.status","status":"idle"}""")
        assertTrue(timeline.snapshot().items.isEmpty())
        apply(stall.replace("warning", "error"), """{"type":"turn.start"}""")
        assertEquals("模型长时间无响应，可按 Esc 中断", (timeline.snapshot().items.single() as NoticeChatItem).text)
    }

    @Test fun watchFailuresSuggestRecoveryOnlyInTheErrorBar() {
        val overflow = "agent watch exceeded its buffered byte limit; attach again to reconcile"
        for (locale in L10nLocale.entries) {
            val strings = L10n.of(locale)
            assertTrue(agentFailureText(overflow, strings) != overflow)
            assertTrue("64" in agentFailureText("an agent history event exceeds 16 MiB", strings))
            assertEquals(overflow, agentHostPrompt(overflow, strings))
            assertEquals("output: $overflow", agentFailureText("output: $overflow", strings))
        }
    }

    @Test fun onlyAdapterPromptsAreLocalizedAndUserCommandAndToolTextAreNeverRewritten() {
        val raw = "Claude CLI 2.1.350 is not validated with this dsh-tui (validated: 2.1.346); continuing"
        val missing = "未安装 Claude Agent SDK：在 dsh-tui 安装目录运行 pnpm add @anthropic-ai/claude-agent-sdk@0.3.346"
        val extra = "\nFound a local Claude Code: /opt/claude"
        for (locale in L10nLocale.entries) {
            val strings = L10n.of(locale)
            val warning = agentHostPrompt(raw, strings)
            assertTrue("2.1.350" in warning && "2.1.346" in warning && "dsh-tui" !in warning)
            val sdk = agentHostPrompt(missing + extra, strings)
            assertTrue("0.3.346" in sdk && "pnpm add" !in sdk && sdk.endsWith(extra))
            assertEquals("Project dsh-tui failed", agentHostPrompt("Project dsh-tui failed", strings))
        }
        apply("""{"type":"notice","level":"warning","text":"$raw"}""",
            """{"type":"user.message","id":"u","text":"$raw"}""",
            """{"type":"user.message","source":"command-output","text":"$raw"}""",
            """{"type":"assistant.delta","attemptId":"a","delta":{"kind":"text","text":"$raw"}}""",
            """{"type":"tool.call","callId":"c","name":"shell"}""",
            """{"type":"tool.result","callId":"c","text":"$raw"}""",
            """{"type":"turn.end","reason":{"kind":"error","message":"$missing"}}""")
        val items = timeline.snapshot().items
        assertEquals(listOf(agentHostPrompt(raw), raw, agentHostPrompt(missing)),
            items.filterIsInstance<NoticeChatItem>().map { it.text })
        assertEquals(raw, items.filterIsInstance<UserChatItem>().single().text)
        assertEquals(raw, items.filterIsInstance<AssistantChatItem>().single().text)
        assertEquals(raw, items.filterIsInstance<ToolChatItem>().single().resultText)
    }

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

    @Test fun teamUsesTheDirectoryCatalogForBothNamesAndModesAndRechecksTheOpenedAddress() {
        val root = io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary("root", java.time.Instant.EPOCH,
            false, false, true, projections = io.github.kouzakiumi.dsh_pocket.core.protocol.SessionProjections(0,
                Json.parseToJsonElement("""{"subagentCatalog":[{"id":"child","mode":"continuable"}]}""").jsonObject))
        val child = io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary("child", java.time.Instant.EPOCH,
            false, false, true, parentSessionId = "root", origin = "subagent")
        val values = Json.parseToJsonElement("""{"agentTeam":{"enabled":true}}""").jsonObject
        val board = checkNotNull(teamBoard("root", values, mapOf("root" to root, "child" to child)))
        assertEquals(null, board.address(board.members.first()))
        val member = board.members.last()
        val address = checkNotNull(board.address(member))
        assertEquals("continuable", address.mode)
        assertEquals(member, board.visited(address))
        assertEquals(null, board.copy(enabled = false).visited(address))
        assertEquals(null, board.copy(members = listOf(member.copy(phase = "failed"))).visited(address))
        assertEquals(null, board.visited(address.copy(parent = "other")))
        assertEquals(null, board.visited(address.copy(mode = "one-shot")))
        assertEquals(null, board.visited(address.copy(teamMember = false)))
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

    @Test fun planReviewUsesTheHostsApprovalLabelsAndKeepsTheRevisionActionSeparate() {
        apply("""{"type":"question.request","request":{"requestId":"p","questions":[{
            "question":"Proceed?","options":[{"label":"Proceed"}],"intent":{"kind":"plan-review",
            "approveAlso":["Use defaults"],"decline":"Keep planning"}}]}}""")
        val request = timeline.snapshot().questions.single()
        assertEquals(AgentPlanReview("Proceed", listOf("Use defaults"), "Keep planning"), request.planReview)
        assertEquals(null, timeline.snapshot().composerQuestion)
    }

    @Test fun onlyMatchedAgentBoundariesSettleARootTurnAndSnapshotsRemainImmutable() {
        apply(
            """{"type":"turn.end","turn":6}""",
            """{"type":"turn.start","turn":7,"time":120}""",
            """{"type":"tool.call","callId":"x","name":"read"}""",
            """{"type":"turn.end","turn":7,"parentCallId":"x"}""",
            """{"type":"session.status","status":"idle"}""",
        )
        val open = timeline.snapshot()
        assertFalse(open.running)
        assertEquals(null, open.turns.single().endSeq)
        assertEquals(7, open.turns.single().turn)
        assertEquals(120L, open.turns.single().start)
        assertTrue((open.items.single() as ToolChatItem).seq!! > open.turns.single().startSeq)
        apply(
            """{"type":"assistant.delta","attemptId":"reply","delta":{"kind":"text","text":"answer"}}""",
            """{"type":"turn.end","turn":6}""",
        )
        val draft = timeline.snapshot()
        assertTrue(draft.running)
        assertTrue((draft.items.last() as AssistantChatItem).streaming)
        assertTrue(open.turns === draft.turns)
        apply(
            """{"type":"assistant.message","attemptId":"reply","blocks":[{"type":"text","text":"answer"}]}""",
            """{"type":"turn.end","turn":7,"time":300}""",
        )
        val finished = timeline.snapshot()
        val reply = finished.items.last() as AssistantChatItem
        val turn = finished.turns.single()
        assertEquals(7, reply.turn)
        assertTrue(reply.seq!! < turn.endSeq!!)
        assertEquals(300L, turn.end)
        assertEquals("completed", turn.reason)
        assertEquals(null, open.turns.single().endSeq)
        apply("""{"type":"session.reset"}""")
        assertTrue(timeline.snapshot().turns.isEmpty())
        assertEquals("completed", finished.turns.single().reason)
    }

    @Test fun missingEndsAndUnsuccessfulTurnsNeverBecomeCompletedOnTheNextStart() {
        apply("""{"type":"turn.start"}""")
        for (kind in listOf("interrupted", "aborted", "error", "blocked", "other")) {
            apply("""{"type":"turn.start"}""", """{"type":"turn.end","reason":{"kind":"$kind"}}""")
        }
        val turns = timeline.snapshot().turns
        assertEquals(listOf(null, "interrupted", "aborted", "error", "blocked", "other"), turns.map { it.reason })
        assertEquals(null, turns.first().endSeq)
        assertEquals((1..6).toList(), turns.map { it.turn })
        assertTrue(turns.zipWithNext().all { (a, b) -> (a.endSeq ?: a.startSeq) < b.startSeq })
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

    @Test fun hostPeerToolNamesCanComeFromAcpTitlesButNeverFromArbitraryAgentText() {
        apply(
            """{"type":"tool.call","callId":"a","name":"mcp__peers__send"}""",
            """{"type":"tool.call","callId":"b","name":"other","presentation":{"title":"mcp__peers__wait"}}""",
            """{"type":"tool.call","callId":"c","name":"other","presentation":{"title":"list_agents"}}""",
        )
        assertEquals(listOf("peers_send", "peers_wait", "other"),
            timeline.snapshot().items.filterIsInstance<ToolChatItem>().map { it.name })
    }

    @Test fun claudeAndAcpCallsUseSharedNamesAndStructuredResultsWithoutTrustingArbitraryTitles() {
        apply(
            """{"type":"tool.call","callId":"b","name":"Bash","argsJson":"{\"cmd\":\"pwd\"}"}""",
            """{"type":"tool.output","callId":"b","text":"partial"}""",
            """{"type":"tool.call","callId":"r","name":"Read","argsJson":"{\"path\":\"src/app.kt\",\"offset\":2}"}""",
            """{"type":"tool.call","callId":"g","name":"Grep","argsJson":"{\"query\":\"needle\"}"}""",
            """{"type":"tool.call","callId":"w","name":"WebFetch","presentation":{"title":"https://example.test/"}}""",
            """{"type":"tool.call","callId":"x","name":"custom.tool","presentation":{"title":"Bash","displayKey":"tool-name-read"}}""",
        )
        val before = timeline.snapshot().items.filterIsInstance<ToolChatItem>()
        assertEquals(listOf("bash", "read", "grep", "web_fetch", "custom.tool"), before.map { it.name })
        fun args(index: Int) = Json.parseToJsonElement(before[index].arguments).jsonObject
        assertEquals("pwd", args(0).text("command"))
        assertEquals("partial", before[0].resultText)
        assertEquals("src/app.kt", args(1).text("file_path"))
        assertEquals(2L, args(1).long("offset"))
        assertEquals("needle", args(2).text("pattern"))
        assertEquals("https://example.test/", args(3).text("url"))
        assertEquals("Bash", args(4).text("description"))
        apply(
            """{"type":"tool.result","callId":"b","text":"raw","presentation":{"card":"terminal","output":"/tmp","exitCode":2}}""",
            """{"type":"tool.output","callId":"b","text":"late output"}""",
            """{"type":"tool.result","callId":"r","text":"raw","presentation":{"card":"read","content":[{"text":"first"},{"text":"\nnext"}]}}""",
            """{"type":"tool.result","callId":"g","text":"raw","presentation":{"card":"search","truncated":true,"total":8,
                "files":[{"path":"a.txt","matches":[{"lineNumber":4,"line":"needle"}]}]}}""",
            """{"type":"tool.result","callId":"w","isError":true,"errorText":"failed","presentation":{"card":"terminal","output":"ignored"}}""",
            """{"type":"tool.result","callId":"x","text":"keep raw","presentation":{"card":"search","files":[]}}""",
        )
        val after = timeline.snapshot().items.filterIsInstance<ToolChatItem>()
        assertEquals(before.map { it.key }, after.map { it.key })
        assertEquals(listOf("/tmp\n[exit 2]", "first\nnext", "a.txt\n  4: needle\n… 8", "failed", "keep raw"), after.map { it.resultText })
        assertEquals(ToolStatus.FAILED, after[3].status)
    }

    @Test fun piTerminalDisplayNeverBecomesApprovalInputOrReplacesAReplayCommand() {
        val call = """{"type":"tool.call","callId":"a","name":"Bash","argsJson":"{}",
            "presentation":{"card":"terminal","title":"bash","command":"cd /work\nprintf 完整"}}"""
        val request = """{"type":"permission.request","request":{"requestId":"p","callId":"a","toolName":"Bash"}}"""
        for (first in listOf(true, false)) {
            timeline.reset()
            if (first) apply(request, call) else apply(call, request)
            val state = timeline.snapshot()
            val row = state.items.single() as ToolChatItem
            assertEquals("{}", row.arguments)
            assertEquals("cd /work", chatToolSummary(row).detail)
            assertEquals(null, state.permissions.single().detail)
            assertFalse(state.permissions.single().command)
        }
        timeline.reset()
        apply(
            """{"type":"tool.call","callId":"old","name":"Bash","argsJson":"{\"command\":\"ls -l\",\"timeout\":5}",
                "presentation":{"card":"terminal","title":"not the command","command":"wrong"}}""",
            """{"type":"tool.result","callId":"old","presentation":{"card":"terminal","output":"历史\n","exitCode":0}}""",
            """{"type":"tool.call","callId":"fake","name":"Bash","presentation":{"card":"generic","command":"wrong"}}""",
        )
        val rows = timeline.snapshot().items.filterIsInstance<ToolChatItem>()
        assertEquals("ls -l", chatToolSummary(rows[0]).detail)
        assertEquals("历史\n", rows[0].resultText)
        assertEquals(null, chatToolSummary(rows[1]).detail)
    }

    @Test fun aChildTerminalKeepsItsOwnCommandAndReplacesTheStreamingTailWithItsFullResult() {
        val output = "开始" + "中".repeat(5100) + "结束"
        apply(
            """{"type":"tool.call","name":"Bash","callId":"run","argsJson":"{\"command\":\"pwd\"}"}""",
            """{"type":"subagent.start","agentId":"worker","parentCallId":"child"}""",
            """{"type":"tool.call","name":"Bash","callId":"run","parentCallId":"child","argsJson":"{}",
                "presentation":{"card":"terminal","command":"cat file"}}""",
            """{"type":"tool.output","callId":"run","parentCallId":"child","text":"$output"}""",
        )
        fun child() = timeline.snapshot().lanes.single().items.single() as ToolChatItem
        assertEquals("cat file", chatToolSummary(child()).detail)
        assertEquals(output.takeLast(4096), child().resultText)
        apply(
            """{"type":"tool.result","callId":"run","parentCallId":"child",
                "presentation":{"card":"terminal","output":"$output","exitCode":0}}""",
        )
        assertEquals(output, child().resultText)
        val parent = timeline.snapshot().items.single() as ToolChatItem
        assertEquals("pwd", chatToolSummary(parent).detail)
        assertEquals(ToolStatus.RUNNING, parent.status)
        assertEquals("", parent.resultText)
    }

    @Test fun terminalResultsKeepTheRealFailureAndOnlyAddMissingStatusLines() {
        fun result(
            error: String? = null, text: String = "", output: String = "", exit: Int? = null, signal: String? = null,
        ): String {
            timeline.reset()
            apply(
                """{"type":"tool.call","callId":"a","name":"Bash"}""",
                buildJsonObject {
                    put("type", "tool.result")
                    put("callId", "a")
                    put("isError", true)
                    if (error != null) put("errorText", error)
                    put("text", text)
                    putJsonObject("presentation") {
                        put("card", "terminal")
                        put("output", output)
                        if (exit != null) put("exitCode", exit)
                        if (signal != null) put("signal", signal)
                    }
                }.toString(),
            )
            val row = timeline.snapshot().items.single() as ToolChatItem
            assertEquals(ToolStatus.FAILED, row.status)
            return row.resultText
        }
        val original = "错误\n\nCommand exited with code 7"
        assertEquals(original, result(error = original, text = "ignored", output = "ignored"))
        assertEquals(original, result(error = original, exit = 1))
        assertEquals("failed\n[exit 2]", result(error = "", text = "failed\n", output = "ignored", exit = 2))
        assertEquals("stopped\n[SIGTERM]", result(output = "stopped", signal = "SIGTERM"))
        assertEquals("failed\n[exit 2]\n", result(text = "failed\n[exit 2]\n", exit = 2))
        assertEquals("[SIGTERM]", result(text = "[SIGTERM]", signal = "SIGTERM"))
        val both = "ended\n[exit 143]\n[SIGTERM]"
        assertEquals(both, result(text = both, exit = 143, signal = "SIGTERM"))
    }

    @Test fun terminalTitlesNeverReplaceTheSubmittedCommandOrBecomeAnApproval() {
        apply(
            """{"type":"tool.call","callId":"s","name":"user_shell","argsJson":"{\"command\":\"pwd\\nls -1 src\"}","presentation":{"card":"terminal","title":"!pwd…"}}""",
            """{"type":"tool.call","callId":"t","name":"shell","presentation":{"card":"terminal","title":"!abbreviated…"}}""",
            """{"type":"tool.call","callId":"e","name":"exec_command","argsJson":"{\"argv\":[\"cat\",\"a b\",\"\"]}","presentation":{"card":"terminal","title":"cat"}}""",
            """{"type":"permission.request","request":{"requestId":"p","callId":"e","toolName":"exec_command"}}""",
        )
        val state = timeline.snapshot()
        val rows = state.items.filterIsInstance<ToolChatItem>()
        assertEquals("pwd\nls -1 src", Json.parseToJsonElement(rows[0].arguments).jsonObject.text("command"))
        assertEquals("{}", rows[1].arguments)
        assertEquals("!abbreviated…", chatToolSummary(rows[1]).detail)
        assertEquals("cat 'a b' ''", state.permissions.single().detail)
        assertTrue(state.permissions.single().command)
        val input = (rows[2].meta as Map<*, *>)[AgentShellInput.KEY] as AgentShellInput
        assertEquals("""{"argv":["cat","a b",""]}""", input.arguments)
    }

    @Test fun codexPresentationIsForDisplayOnlyRegardlessOfPermissionOrdering() {
        val call = """{"type":"tool.call","callId":"r","name":"shell","argsJson":"{\"command\":[\"cat\",\"src/file.kt\"]}",
            "presentation":{"card":"generic","displayKey":"tool-name-read","title":"file.kt"}}"""
        val request = """{"type":"permission.request","request":{"requestId":"p","callId":"r","toolName":"shell"}}"""
        for (first in listOf(true, false)) {
            timeline.reset()
            if (first) apply(request, call) else apply(call, request)
            val state = timeline.snapshot()
            val tool = state.items.single() as ToolChatItem
            assertEquals("read", tool.name)
            assertEquals("file.kt", Json.parseToJsonElement(tool.arguments).jsonObject.text("file_path"))
            assertEquals(ToolStatus.AWAITING_APPROVAL, tool.status)
            assertEquals("bash", state.permissions.single().title)
            assertEquals("cat src/file.kt", state.permissions.single().detail)
        }
        timeline.reset()
        apply(request)
        assertEquals(null, timeline.snapshot().permissions.single().detail)
        apply(
            """{"type":"tool.call","callId":"g","name":"user_shell","presentation":{"displayKey":"tool-name-grep","title":"needle"}}""",
            """{"type":"tool.call","callId":"l","name":"shell","presentation":{"displayKey":"tool-name-glob","title":"src"}}""",
            """{"type":"tool.call","callId":"t","name":"shell","argsJson":"{\"command\":[\"git\",\"status\"]}"}""",
            """{"type":"tool.call","callId":"i","name":"view_image","argsJson":"{\"path\":\"a.png\"}"}""",
            """{"type":"tool.call","callId":"a","name":"collab_agent","argsJson":"{\"tool\":\"wait\"}"}""",
        )
        val rows = timeline.snapshot().items.filterIsInstance<ToolChatItem>()
        assertEquals(listOf("grep", "glob", "bash", "read_image", "subagent"), rows.map { it.name })
        assertEquals("needle", Json.parseToJsonElement(rows[0].arguments).jsonObject.text("pattern"))
        assertEquals("git status", Json.parseToJsonElement(rows[2].arguments).jsonObject.text("command"))
        assertEquals(mapOf("collab" to "wait"), rows[4].meta)
    }

    @Test fun toolDiffsSurviveStreamingAndDoNotReplaceAClaudeEditSnippetWithAWholeFile() {
        apply(
            """{"type":"tool.call","callId":"a","name":"apply_patch","presentation":{"card":"diff",
                "diffs":[{"path":"added.txt","oldText":null,"newText":"new file"}]}}""",
            """{"type":"tool.output","callId":"a","text":"working"}""",
            """{"type":"tool.result","callId":"a","text":"ok"}""",
            """{"type":"tool.call","callId":"u","name":"apply_patch","presentation":{"card":"diff","title":"change",
                "diffs":[{"path":"u.kt","patch":"--- a/u.kt\n+++ b/u.kt\n@@ -1 +1 @@\n-old\n+new\n@@ -10 +10 @@\n-last\n+end\n"}]}}""",
            """{"type":"tool.result","callId":"u","text":""}""",
            """{"type":"tool.call","callId":"c","name":"Edit","argsJson":"{\"path\":\"c.kt\",\"old_string\":\"a\",\"new_string\":\"b\"}"}""",
            """{"type":"tool.result","callId":"c","structured":{"diffs":[{"path":"c.kt","oldText":"whole a","newText":"whole b"}]}}""",
            """{"type":"tool.call","callId":"d","name":"MultiEdit","argsJson":"{\"file_path\":\"d.kt\"}"}""",
            """{"type":"tool.result","callId":"d","presentation":{"card":"diff","diffs":[{"path":"d.kt","oldText":"x","newText":"y"}]}}""",
        )
        val rows = timeline.snapshot().items.filterIsInstance<ToolChatItem>()
        assertEquals(listOf("write", "edit", "edit", "edit"), rows.map { it.name })
        assertEquals("create", (rows[0].meta as Map<*, *>)["operation"])
        assertEquals("new file", Json.parseToJsonElement(rows[0].arguments).jsonObject.text("content"))
        val hunks = (rows[1].meta as Map<*, *>)["diffs"] as List<*>
        assertEquals(listOf("new", "end"), hunks.map { (it as Map<*, *>)["newText"] })
        assertEquals(null, rows[2].meta)
        assertEquals("c.kt", Json.parseToJsonElement(rows[2].arguments).jsonObject.text("file_path"))
        assertEquals(listOf(mapOf("path" to "d.kt", "oldText" to "x", "newText" to "y")), (rows[3].meta as Map<*, *>)["diffs"])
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

    @Test fun piDialogOptionsRequireARecognizedCallAndNeverAuthorizeTheSession() {
        val event = """{"type":"permission.request","request":{"requestId":"pi-ui-abc:1",
            "callId":"pi-ui-abc","callKind":"other","toolName":"Select",
            "input":{"method":"select","title":"选择演示主题","options":["砂金","湖蓝","Cancel","No thanks"]},
            "options":[{"kind":"allow-once","id":"choice-0","label":"砂金"},
                {"kind":"allow-once","id":"choice-1","label":"湖蓝"},
                {"kind":"reject","id":"choice-2","label":"Cancel"},
                {"kind":"reject","id":"choice-3","label":"No thanks"}]}}"""
        fun parse(raw: String, backend: String = "acp:pi"): AgentPermissionRequest {
            timeline.reset()
            timeline.apply(listOf(Json.parseToJsonElement(raw).jsonObject), backend)
            return timeline.snapshot().permissions.single()
        }
        val question = parse(event)
        assertTrue(question.piQuestion)
        assertTrue(timeline.snapshot().awaitingAnswer)
        assertFalse(timeline.snapshot().awaitingApproval)
        assertEquals("选择演示主题", question.title)
        assertEquals(listOf("砂金", "湖蓝", "Cancel", "No thanks"), question.choices.map { it.label })
        assertEquals(listOf("choice-0", "choice-1", "choice-2", "choice-3"), permissionChoices(question).map { it.second })
        val single = parse(event.replaceFirst("allow-once", "allow-always"))
        val chat = AgentChat("acp:pi", key = "acp:pi/s", timeline = timeline.snapshot())
        val bypass = chat.copy(capabilities = chat.capabilities.copy(modes = listOf(AgentOption("danger-full-access", "Full"))))
        assertEquals(listOf("choice-1", "choice-2", "choice-3"), permissionChoices(single).map { it.second })
        assertEquals(null, bypass.sessionGrant(single))
        val ambiguous = parse(event.replace("choice-2", "choice-1").replaceFirst("allow-once", "allow-always"))
        assertEquals(listOf("choice-3"), permissionChoices(ambiguous).map { it.second })
        val empty = parse(event.substringBeforeLast("\"options\"") + "\"options\":[]}}")
        assertEquals(listOf("reject"), permissionChoices(empty).map { it.first.wire })
        assertFalse(parse(event, "acp:other").piQuestion)
        assertFalse(parse(event.replace("pi-ui-", "generic-")).piQuestion)
        assertFalse(parse(event.replace("\"other\"", "\"execute\"")).piQuestion)
        assertFalse(parse(event.replace("\"select\"", "\"unknown\"")).piQuestion)
        assertTrue(timeline.snapshot().awaitingApproval)
    }

    @Test fun permissionPreviewUsesOnlyTheLinkedToolAndShowsTheWholeCommandAndReason() {
        val command = "echo " + "target".repeat(90) + " --last"
        apply(
            """{"type":"tool.call","callId":"target","name":"Bash","argsJson":"{\"cmd\":\"$command\",\"description\":\"Run checks\"}"}""",
            """{"type":"tool.call","callId":"other","name":"Write","argsJson":"{\"path\":\"private.txt\"}"}""",
            """{"type":"permission.request","request":{"requestId":"r","callId":"target","reason":"Needs permission","displayReason":{"zh":"需要授权"}}}""",
        )
        val request = timeline.snapshot().permissions.single()
        assertEquals("bash", request.title)
        assertEquals(command, request.detail)
        assertEquals("Run checks", request.description)
        assertEquals("Needs permission", request.reason)
        assertEquals("需要授权", request.displayReason["zh"])
    }

    @Test fun aLateCommandReplacesAnOpenTicketButAnIdenticalReplayDoesNot() {
        apply("""{"type":"permission.request","request":{"requestId":"r","callId":"c","toolName":"shell"}}""")
        val original = timeline.snapshot().permissions.single()
        val call = """{"type":"tool.call","callId":"c","name":"shell","argsJson":"{\"command\":[\"git\",\"status\"]}"}"""
        apply(call)
        val shown = timeline.snapshot().permissions.single()
        assertTrue(shown.ticket !== original.ticket)
        assertEquals("git status", shown.detail)
        apply(call)
        assertTrue(shown === timeline.snapshot().permissions.single())
        apply("""{"type":"permission.request","request":{"requestId":"r","toolName":"NotebookEdit","input":{"notebook_path":"notes.ipynb"}}}""")
        val next = timeline.snapshot().permissions.single()
        assertEquals("edit", next.title)
        assertEquals("notes.ipynb", next.detail)
        assertFalse(next.command)
        apply(call)
        assertTrue(next === timeline.snapshot().permissions.single())
    }

    @Test fun patchApprovalListsProposedPathsWithoutTreatingThePatchAsApplied() {
        apply(
            """{"type":"permission.request","request":{"requestId":"p","toolName":"apply_patch",
                "input":{"input":"*** Begin Patch\n*** Add File: one.txt\n+secret\n*** Delete File: two.txt\n*** End Patch"}}}""",
        )
        val view = timeline.snapshot()
        assertEquals("one.txt\ntwo.txt", view.permissions.single().detail)
        assertTrue(view.items.isEmpty())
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

    @Test fun planReviewStaysOnRecordAfterSettlementAndResetsWithSession() {
        apply(
            """{"type":"question.request","time":1000,"request":{"requestId":"p1",
                "questions":[{"question":"Approve?","detail":"# Heading\nBody",
                "intent":{"kind":"plan-review","approve":"Go","decline":"Revise"}}]}}""",
            """{"type":"question.request","time":2000,"request":{"requestId":"p1",
                "questions":[{"question":"Approve?","detail":"# Heading\nUpdated",
                "intent":{"kind":"plan-review","approve":"Go"}}]}}""",
            """{"type":"question.request","time":3000,"request":{"requestId":"p-blank",
                "questions":[{"question":"Approve?","detail":"   \n  ",
                "intent":{"kind":"plan-review","approve":"Go"}}]}}""",
        )
        val pending = timeline.snapshot().plans.single()
        assertEquals(AgentPlan("p1", "# Heading\nUpdated", 1000L, open = true), pending)
        apply("""{"type":"question.settled","requestId":"p1"}""")
        val settled = timeline.snapshot()
        assertEquals(listOf("p-blank"), settled.questions.map { it.requestId })
        apply("""{"type":"question.settled","requestId":"p-blank"}""")
        assertTrue(timeline.snapshot().questions.isEmpty())
        assertEquals(AgentPlan("p1", "# Heading\nUpdated", 1000L, open = false), settled.plans.single())
        assertEquals("Heading", agentPlanTitle("# Heading\nBody", "Plans"))
        assertEquals("Plans", agentPlanTitle("   \n##   ", "Plans"))
        apply("""{"type":"session.reset"}""")
        assertTrue(timeline.snapshot().plans.isEmpty())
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

    @Test fun claudeCodexAndAcpEventsHideDockToolsPreserveReadLinesDiffsRelaysAndUserStops() {
        apply(
            """{"type":"turn.start","turn":1}""",
            """{"type":"tool.call","callId":"tc","name":"TaskCreate","argsJson":"{\"subject\":\"x\"}"}""",
            """{"type":"tool.call","callId":"us","name":"update_steps","argsJson":"{\"steps\":[]}"}""",
            """{"type":"tool.call","callId":"r1","name":"Read","argsJson":"{\"file_path\":\"/w/a.txt\"}"}""",
            """{"type":"tool.result","callId":"r1","presentation":{"card":"read","path":"/w/a.txt",
                "content":[{"type":"text","text":"     1→first\n     2→second\n"}]}}""",
            """{"type":"tool.call","callId":"r2","name":"Read","argsJson":"{\"file_path\":\"/w/b.txt\"}"}""",
            """{"type":"tool.result","callId":"r2","text":"plain text"}""",
            """{"type":"tool.call","callId":"w1","name":"Write file","argsJson":"{}"}""",
            """{"type":"tool.result","callId":"w1","structured":{"diffs":[{"path":"n.txt","oldText":null,"newText":"hello"}]}}""",
            """{"type":"permission.request","request":{"requestId":"p1","toolName":"Bash","callId":"r1",
                "options":[{"id":"once","kind":"allow-once","label":"Allow once"},
                           {"id":"blank","kind":"allow-always","label":"   "},
                           {"id":"legacy","kind":"reject","name":"Deny legacy"}]}}""",
            """{"type":"agent.message","message":{"messageId":"m1","from":"scout","to":"tester",
                "text":"look in auth/","state":"issued","observedAt":5}}""",
            """{"type":"agent.message","message":{"messageId":"m1","text":"","state":"delivered","observedAt":9}}""",
            """{"type":"turn.cancel.request","turn":1,"cause":"user"}""",
            """{"type":"turn.end","turn":1,"reason":{"kind":"interrupted"}}""",
            """{"type":"turn.start","turn":2}""",
            """{"type":"turn.end","turn":2,"reason":{"kind":"interrupted"}}""",
            """{"type":"turn.start","turn":3}""",
            """{"type":"turn.end","turn":3,"reason":{"kind":"other","label":"max_output_tokens"}}""",
        )
        val view = timeline.snapshot()
        val tools = view.items.filterIsInstance<ToolChatItem>().associateBy { it.callId }
        assertFalse("tc" in tools)
        assertFalse("us" in tools)
        @Suppress("UNCHECKED_CAST")
        val readMeta = tools.getValue("r1").meta as Map<String, Any>
        assertEquals(
            listOf(mapOf("number" to 1, "text" to "first"), mapOf("number" to 2, "text" to "second")),
            readMeta["lines"],
        )
        assertFalse((tools.getValue("r2").meta as? Map<*, *>)?.containsKey("lines") == true)
        @Suppress("UNCHECKED_CAST")
        val acpDiffs = (tools.getValue("w1").meta as Map<String, Any>)["diffs"]
        assertEquals(listOf(mapOf("path" to "n.txt", "oldText" to null, "newText" to "hello")), acpDiffs)

        val choices = view.permissions.single().choices
        assertEquals(listOf("Allow once", null, "Deny legacy"), choices.map { it.label })

        val relay = view.relays.single()
        assertEquals(AgentRelay("m1", "scout", "tester", "look in auth/", "delivered", 5L), relay)

        assertEquals(listOf("aborted", "interrupted", "max-tokens"), view.turns.map { it.reason })
        val notices = view.items.filterIsInstance<NoticeChatItem>().map { it.kind }
        assertEquals(listOf("aborted", "interrupted", "max-tokens"), notices)

        apply("""{"type":"session.reset"}""")
        assertTrue(timeline.snapshot().relays.isEmpty())
    }

    @Test fun todoWriteNormalizesDoneAndSkippedStatusesToCompleted() {
        apply(
            """{"type":"turn.start","turn":1}""",
            """{"type":"todo.write","items":[
                {"content":"Step 1","status":"done"},
                {"content":"Step 2","status":"skipped"},
                {"content":"Step 3","status":"in_progress"},
                {"content":"Step 4","status":"failed"}
            ]}""",
        )
        assertEquals(
            listOf(
                "Step 1" to "completed",
                "Step 2" to "completed",
                "Step 3" to "in_progress",
                "Step 4" to "pending",
            ),
            timeline.snapshot().todos.map { it.content to it.status },
        )
    }

    @Test fun toolDiffsPreserveUnifiedPatchLineStartsAndMarkFullFileAcpDiffs() {
        apply(
            """{"type":"tool.call","callId":"p","name":"apply_patch","presentation":{"card":"diff",
                "diffs":[{"path":"p.kt","patch":"--- a/p.kt\n+++ b/p.kt\n@@ -10,2 +12,3 @@\n-old\n+new\n"}]}}""",
            """{"type":"tool.result","callId":"p","text":"ok"}""",
            """{"type":"tool.call","callId":"e","name":"edit_file","argsJson":"{\"Path\":\"src/App.kt\",\"Target\":\"old\",\"Replacement\":\"new\"}"}""",
            """{"type":"tool.result","callId":"e","presentation":{"card":"diff",
                "diffs":[{"path":"src/App.kt","oldText":"line1\nold\nline3","newText":"line1\nnew\nline3"}]}}""",
        )
        val rows = timeline.snapshot().items.filterIsInstance<ToolChatItem>()
        val patchMeta = rows[0].meta as Map<*, *>
        val patchHunk = (patchMeta["diffs"] as List<*>).single() as Map<*, *>
        assertEquals("10", patchHunk["oldStart"])
        assertEquals("12", patchHunk["newStart"])
        assertEquals(null, patchMeta["fullFile"])

        val editMeta = rows[1].meta as Map<*, *>
        assertEquals("edit", rows[1].name)
        assertEquals(true, editMeta["fullFile"])
        assertEquals(
            listOf(mapOf("path" to "src/App.kt", "oldText" to "line1\nold\nline3", "newText" to "line1\nnew\nline3")),
            editMeta["diffs"],
        )
    }
}

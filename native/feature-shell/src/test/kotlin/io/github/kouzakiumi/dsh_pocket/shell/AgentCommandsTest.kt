package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.agent.AgentChat
import io.github.kouzakiumi.dsh_pocket.agent.AgentCommandKind
import io.github.kouzakiumi.dsh_pocket.agent.AgentTimelineSnapshot
import io.github.kouzakiumi.dsh_pocket.agent.AgentUsage
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import org.junit.Assert.*
import org.junit.Test

class AgentCommandsTest {
    private val strings = L10n.forTag("zh")
    private val caps = AgentSessionCapabilities(
        modes = listOf(AgentOption("plan", "Plan")),
        commands = listOf(AgentCommand("new"), AgentCommand("model"), AgentCommand("mode"),
            AgentCommand("cost", "Session costs", "unused"), AgentCommand("review", "comment", "<PR>"),
            AgentCommand("status"), AgentCommand("review"), AgentCommand("bad name"), AgentCommand("/inject")),
        compact = true, init = true, login = true,
    )

    @Test fun directSubmissionUsesOnlyExactNamesAndDoesNotLeakUnavailableActions() {
        val other = AgentBackendInfo("claude", "Claude", false, true, oauth = "missing")
        val host = AgentChat("codex", capabilities = AgentSessionCapabilities(commands = listOf(
            AgentCommand("model-preview"), AgentCommand("model"), AgentCommand("Review-PR"),
            AgentCommand("Review", argumentHint = "<PR>"), AgentCommand("review"), AgentCommand("terminal"),
        )))
        val rows = agentCommands(strings, host, other, terminalSupported = false)
        assertEquals(AgentCommandKind.App, agentCommandKind(rows, "SETTINGS"))
        assertEquals(AgentCommandKind.App, agentCommandKind(rows, "new"))
        assertEquals(AgentCommandKind.App, agentCommandKind(rows, "clear"))
        assertEquals("clear", agentCommandMatches(withAgentAlias(strings, rows, "clear"), "clear").first().name)
        assertEquals(AgentCommandKind.Unsupported, agentCommandKind(rows, "channel"))
        assertEquals(AgentCommandKind.Unsupported, agentCommandKind(rows, "login"))
        assertEquals(AgentCommandKind.Unsupported, agentCommandKind(rows, "terminal"))
        assertEquals(AgentCommandKind.Unsupported, agentCommandKind(rows, "model"))
        assertTrue(agentCommandMatches(rows, "model").isEmpty())
        assertEquals(AgentCommandKind.Unknown, agentCommandKind(rows, "modeled"))
        assertEquals(AgentCommandKind.Unknown, agentCommandKind(rows, "rev"))
        assertEquals(AgentCommandKind.Vendor, agentCommandKind(rows, "review-pr"))
        assertEquals(AgentCommandKind.Argument, agentCommandKind(rows, "review"))
        assertEquals("Review", agentCommandMatches(rows, "review").first().name)
        assertEquals(1, rows.count { it.name.equals("review", true) })
    }

    @Test fun piOptionalHintsPreserveTheCliActionAndRequiredArgumentsStayRequired() {
        val caps = AgentSessionCapabilities(compact = true, commands = listOf(
            AgentCommand("compact", argumentHint = "optional custom instructions"),
            AgentCommand("steering", argumentHint = "(no args to show) all | one-at-a-time"),
            AgentCommand("follow-up", argumentHint = "(no args to show) all | one-at-a-time"),
            AgentCommand("custom", argumentHint = "optional arguments"),
            AgentCommand("name", argumentHint = "<name>"),
            AgentCommand("autocompact", argumentHint = "on|off|toggle"),
        ))
        fun commands(id: String) = agentCommands(strings, AgentChat(id, capabilities = caps), null)
        val pi = commands("acp:pi")
        for (name in listOf("compact", "steering", "follow-up", "custom")) {
            assertEquals(AgentCommandKind.OptionalArgument, agentCommandKind(pi, name))
            assertEquals(AgentCommandKind.Argument, agentCommandKind(commands("acp:other"), name))
        }
        for (name in listOf("name", "autocompact")) assertEquals(AgentCommandKind.Argument, agentCommandKind(pi, name))
        val compact = pi.single { it.name == "compact" }
        assertEquals("optional custom instructions", compact.hint)
        assertEquals(-1, AgentPickerFocus(compact).indexIn(listOf(compact.copy(optionalArgument = false))))
    }

    @Test fun livePickerFocusFollowsItsWireButNeverSelectsASubstituteAfterWithdrawal() {
        val rev = ComposerCommand("rev", "Rev", "short")
        val review = ComposerCommand("review", "Review", "full")
        val rows = agentCommandMatches(listOf(review, rev), "rev")
        val focus = AgentPickerFocus(rows.first())
        assertEquals("rev", focus.wire)
        assertEquals(1, focus.indexIn(listOf(review, rev.copy(description = "new label"))))
        assertEquals(-1, focus.indexIn(agentCommandMatches(listOf(review), "rev")))
        assertEquals(-1, focus.indexIn(listOf(rev.copy(app = true))))
        assertEquals(-1, focus.indexIn(listOf(rev.copy(hint = "<pr>"))))
        val highlighted = AgentPickerFocus(review)
        assertEquals(1, highlighted.indexIn(rows))
        assertEquals(0, highlighted.indexIn(listOf(review, rev)))
    }

    @Test fun agentPaletteUsesTheCaretAndNeverReopensTheHintForWrittenArguments() {
        fun query(text: String, caret: Int = text.length) = AgentPickerInput(text, caret).query()
        assertEquals("", query("/"))
        assertEquals("re", query("  /reexisting draft", 5))
        assertEquals("review ", query("/review "))
        assertNull(query("/review argument"))
        assertNull(query("/review argument", 8))
        assertEquals("review", query("/review argument", 7))
        assertNull(query("/review\n"))
        assertNull(query("prompt /status"))
        assertNull(query("/status", 0))
        assertNull(query("/status", 8))
    }

    @Test fun capacityAloneNeverCreatesAContextActionAndVendorUsageCanStillRun() {
        val host = AgentBackendInfo("acp:probe", "Probe", true, true, auth = "ok")
        val chat = AgentChat(host.id, timeline = AgentTimelineSnapshot(usage = AgentUsage(max = 5000)),
            capabilities = AgentSessionCapabilities(commands = listOf(AgentCommand("usage"))))
        val commands = agentCommands(strings, chat, host)
        assertFalse(commands.any { it.name == "context" || it.name == "login" })
        assertFalse(commands.single { it.name == "usage" }.app)
        val measured = chat.copy(timeline = AgentTimelineSnapshot(usage = AgentUsage(used = 0, max = 5000)))
        assertTrue(agentCommands(strings, measured, host).single { it.name == "context" }.app)
    }

    @Test fun modelCommandSurvivesAnEmptyDeclaredCatalogButDoesNotWakeAnUnstartedAcpAgent() {
        val empty = AgentSessionCapabilities(modelsDeclared = true)
        val codex = AgentChat("codex", key = "codex/s1", capabilities = empty)
        assertTrue(agentCommands(strings, codex, null).single { it.name == "model" }.app)
        val acp = AgentChat("acp:test")
        assertFalse(agentCommands(strings, acp, null).any { it.name == "model" })
        assertTrue(agentCommands(strings, acp.copy(key = "acp:test/s1"), null).single { it.name == "model" }.app)
    }

    @Test fun acpVendorRowsWinExceptModelAndMode() {
        val chat = AgentChat("acp:test", key = "acp:test/1", capabilities = caps)
        val backend = AgentBackendInfo("acp:test", "Test", true, true, oauth = "ok")
        val rows = agentCommands(strings, chat, backend)
        assertEquals(rows.size, rows.distinctBy { it.name }.size)
        assertEquals(listOf("model", "mode", "context", "compact", "init"), rows.take(5).map { it.name })
        assertTrue(rows.single { it.name == "channel" }.app)
        assertTrue(rows.filter { it.name in setOf("model", "mode") }.all { it.app && it.group == strings.agentSlashGroupApp })
        assertEquals(listOf("new", "cost", "review", "status"), rows.filterNot { it.app }.map { it.name })
        assertTrue(rows.filterNot { it.app }.all { it.group == "Test" })
        assertEquals("<PR>", rows.single { it.name == "review" }.hint)
        assertEquals(strings.agentCmdReviewHint, rows.single { it.name == "review" }.description)
        assertEquals("unused", rows.single { it.name == "cost" }.hint)
    }

    @Test fun onlyNativeAgentsOpenVendorCostAsUsageAndUseTheirPermissionNames() {
        val rows = agentCommands(strings, AgentChat("claude", capabilities = caps), null)
        assertTrue(rows.single { it.name == "new" }.app)
        assertTrue(rows.single { it.name == "permissions" }.app)
        val cost = rows.single { it.name == "cost" }
        assertTrue(cost.app)
        assertNull(cost.hint)
        assertFalse(rows.any { it.name == "channel" })
        val codex = agentCommands(strings, AgentChat("codex", capabilities = caps), null)
        assertTrue(codex.single { it.name == "approvals" }.app)
        val plain = agentCommands(strings, AgentChat("other"), null)
        assertFalse(plain.any { it.name in setOf("mode", "model", "compact", "init", "context") })
    }

    @Test fun mcpIsALocalPageExceptWhenTheAcpVendorOwnsIt() {
        val commands = AgentSessionCapabilities(commands = listOf(AgentCommand("mcp")))
        fun mcp(name: String) = agentCommands(strings, AgentChat(name, capabilities = commands), null).single { it.name == "mcp" }
        assertTrue(mcp("claude").app)
        assertFalse(mcp("acp:custom").app)
    }
}

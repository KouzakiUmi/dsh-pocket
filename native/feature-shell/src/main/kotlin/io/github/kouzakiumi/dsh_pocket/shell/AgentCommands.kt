package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.key.KeyEvent
import io.github.kouzakiumi.dsh_pocket.agent.AgentChat
import io.github.kouzakiumi.dsh_pocket.agent.AgentCommandKind
import io.github.kouzakiumi.dsh_pocket.agent.AgentPalette
import io.github.kouzakiumi.dsh_pocket.agent.hasSharedChannels
import io.github.kouzakiumi.dsh_pocket.agent.hasContextInfo
import io.github.kouzakiumi.dsh_pocket.agent.hasUsageInfo
import io.github.kouzakiumi.dsh_pocket.agent.offersModelCommand
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import kotlinx.coroutines.isActive

private data class Face(val title: String, val detail: String, val glyph: Int)

private fun face(name: String, s: L10n): Face? =
    when (name) {
        "new" -> Face(s.commonNewChat, s.agentSlashNewHint, 0xe03f)
        "clear" -> Face(s.agentSlashClearLabel, s.agentSlashNewHint, 0xe036)
        "login" -> Face(s.agentSlashLoginLabel, s.agentSlashLoginHint, 0xe0b9)
        "channel" -> Face(s.channelSlashLabel, s.channelSlashHint, 0xe087)
        "model" -> Face(s.stateModelLabel, s.agentSlashModelHint, 0xe077)
        "mode", "permissions", "approvals" -> Face(s.agentControlMode, s.agentSlashModeHint, 0xe083)
        "context" -> Face(s.agentSlashContextLabel, s.agentSlashContextHint, 0xe0bd)
        "compact" -> Face(s.stateCompactLabel, s.stateCommandCompactDescription, 0xe052)
        "init" -> Face(s.agentSlashInitLabel, s.agentSlashInitHint, 0xe04c)
        "status" -> Face(s.agentSlashDetailsLabel, s.agentSlashDetailsHint, 0xe0af)
        "resume" -> Face(s.agentBackendHistory, s.agentSlashHistoryHint, 0xe0ae)
        "settings" -> Face(s.agentSettingsTitle, s.agentSettingsEntryHint, 0xe03c)
        "terminal" -> Face(s.botsTerminal, s.terminalCommandHint, 0xe04d)
        "cost" -> Face(s.agentCmdCost, s.agentCmdCostHint, 0xe0bc)
        "usage" -> Face(s.agentCmdUsage, s.agentCmdUsageHint, 0xe0bd)
        "agents" -> Face(s.agentCmdAgents, s.agentCmdAgentsHint, 0xe0a3)
        "mcp" -> Face(s.agentCmdMcp, s.agentCmdMcpHint, 0xe0a1)
        "review" -> Face(s.agentCmdReview, s.agentCmdReviewHint, 0xe0ed)
        "security-review" -> Face(s.agentCmdSecurityReview, s.agentCmdSecurityReviewHint, 0xe082)
        "pr-comments" -> Face(s.agentCmdPrComments, s.agentCmdPrCommentsHint, 0xe0b3)
        "memory" -> Face(s.agentCmdMemory, s.agentCmdMemoryHint, 0xe059)
        "todos" -> Face(s.agentCmdTodos, s.agentCmdTodosHint, 0xe02a)
        "export" -> Face(s.agentCmdExport, s.agentCmdExportHint, 0xe043)
        "hooks" -> Face(s.agentCmdHooks, s.agentCmdHooksHint, 0xe0a8)
        "plugin" -> Face(s.agentCmdPlugin, s.agentCmdPluginHint, 0xe0a0)
        "add-dir" -> Face(s.agentCmdAddDir, s.agentCmdAddDirHint, 0xe040)
        "diff" -> Face(s.agentCmdDiff, s.agentCmdDiffHint, 0xe091)
        "plan" -> Face(s.agentCmdPlan, s.agentCmdPlanHint, 0xe0a6)
        "mention" -> Face(s.agentCmdMention, s.agentCmdMentionHint, 0xe0ac)
        "undo" -> Face(s.agentCmdUndo, s.agentCmdUndoHint, 0xe039)
        "goal" -> Face(s.agentCmdGoal, s.agentCmdGoalHint, 0xe0a5)
        "schedule" -> Face(s.agentCmdSchedule, s.agentCmdScheduleHint, 0xe018)
        "browser" -> Face(s.agentCmdBrowser, s.agentCmdBrowserHint, 0xe00d)
        else -> null
    }

/** Agent commands come from the attachment, never commands/list or skills/list of the selected DSH chat. */
internal fun agentCommands(
    s: L10n, chat: AgentChat, backend: AgentBackendInfo?, terminalSupported: Boolean = true,
): List<ComposerCommand> {
    val caps = chat.capabilities
    val source = backend?.takeIf { it.id == chat.backendId }
    val acp = chat.backendId.startsWith("acp:")
    val mode = when (chat.backendId) {
        "codex" -> "approvals"
        "claude" -> "permissions"
        else -> "mode"
    }
    val own = buildList {
        add("new")
        if (chat.offersModelCommand) add("model")
        if (caps.modes.isNotEmpty()) add(mode)
        if (chat.hasContextInfo) add("context")
        if (caps.goals) add("goal")
        if (caps.compact) add("compact")
        if (caps.init) add("init")
        add("status")
        add("resume")
        if (caps.login || source?.offerSignIn == true) add("login")
        if (source?.hasSharedChannels == true) add("channel")
        if (terminalSupported) add("terminal")
        add("settings")
    }
    val vendor = caps.commands.filter { command ->
        command.name.isNotBlank() && command.name.none { it.isWhitespace() || it.isISOControl() || it == '/' }
    }.distinctBy { it.name.lowercase() }
    return buildList {
        for (name in own) {
            if (acp && name != "model" && name != mode && vendor.any { it.name.equals(name, true) }) continue
            val label = face(name, s) ?: continue
            add(ComposerCommand(name, label.title, label.detail, app = true, group = s.agentSlashGroupApp, glyph = label.glyph))
        }
        for (command in vendor) {
            val name = command.name.lowercase()
            if (name == "model" || name == "terminal" && !terminalSupported ||
                (if (acp) name == "mode" else name in own)) continue
            val opens = !acp && when (name) {
                "cost", "usage" -> chat.hasUsageInfo
                "agents", "mcp" -> true
                "mode", "permissions", "approvals" -> caps.modes.isNotEmpty()
                else -> false
            }
            val label = face(name, s)
            val detail = command.description.orEmpty().trim()
            val localized = detail.isEmpty() || !s.locale.tag.startsWith("en") && detail.none { it in '㐀'..'鿿' }
            val hint = command.argumentHint?.trim()?.takeIf { !opens && it.isNotEmpty() }
            // Pi advertises a hint even for commands that can show their current value without an argument.
            val optional = chat.backendId == "acp:pi" && when (name) {
                "compact", "steering", "follow-up" -> true
                "name", "autocompact" -> false
                else -> hint.equals("optional arguments", ignoreCase = true)
            }
            val wire = if (opens) name else command.name
            add(ComposerCommand(wire, label?.title ?: wire, if (localized && label != null) label.detail else detail,
                hint, app = opens, group = source?.label ?: chat.backendId, glyph = label?.glyph, optionalArgument = optional))
        }
    }
}

/** Only an exact wire name can authorize a submission. Localized labels and fuzzy results are display aids. */
internal fun agentCommandKind(commands: List<ComposerCommand>, name: String): AgentCommandKind {
    val match = commands.firstOrNull { it.name.equals(name, ignoreCase = true) }
    if (match != null) return when {
        match.app -> AgentCommandKind.App
        match.optionalArgument -> AgentCommandKind.OptionalArgument
        match.hint != null -> AgentCommandKind.Argument
        else -> AgentCommandKind.Vendor
    }
    return when (name.lowercase()) {
        "clear" -> AgentCommandKind.App
        "mode", "permissions", "approvals" -> if (commands.any {
                it.app && it.name in setOf("mode", "permissions", "approvals")
            }) AgentCommandKind.App else AgentCommandKind.Unsupported
        "new", "model", "context", "usage", "cost", "agents", "mcp", "compact", "goal", "init",
        "status", "resume", "login", "terminal", "channel", "settings" -> AgentCommandKind.Unsupported
        else -> AgentCommandKind.Unknown
    }
}

/** Keep aliases out of the default menu but show their exact local action when typed. */
internal fun withAgentAlias(s: L10n, commands: List<ComposerCommand>, query: String): List<ComposerCommand> {
    val alias = query.lowercase()
    if (alias !in setOf("clear", "permissions", "mode", "approvals") ||
        commands.any { it.name.equals(alias, true) } || agentCommandKind(commands, alias) != AgentCommandKind.App) return commands
    val label = face(alias, s) ?: return commands
    return commands + ComposerCommand(alias, label.title, label.detail, app = true, group = s.agentSlashGroupApp,
        glyph = label.glyph)
}

/** A fresh picker belongs to the current login and visit, even when the Agent is embedded in Home. */
@Composable
internal fun rememberAgentCommandPalette(
    model: ChatHostModel, strings: L10n, terminal: AgentTerminalVisit, current: () -> Boolean,
): AgentPalette = key(model, model.loginIdentity, model.agentCommandInventory, strings, terminal) {
    val scope = rememberCoroutineScope()
    val live by rememberUpdatedState(current)
    val login = model.loginIdentity
    val inventory = model.agentCommandInventory
    remember {
        AgentCommandPalette(model, strings, terminal) {
            // A grant can be replaced between a touch and its dispatch, before recomposition.
            scope.isActive && model.loginIdentity == login && model.agentCommandInventory === inventory && live()
        }
    }
}

internal class AgentCommandPalette(
    private val model: ChatHostModel,
    private val strings: L10n,
    private val terminal: AgentTerminalVisit,
    private val active: () -> Boolean,
) : AgentPalette {
    private val picker = ComposerPicker()
    override fun resolve(chat: AgentChat, backend: AgentBackendInfo?, name: String): AgentCommandKind {
        if (!active()) return AgentCommandKind.Unsupported
        return agentCommandKind(agentCommands(strings, chat, backend, terminal.available), name)
    }
    override fun key(event: KeyEvent) = picker.key(event)
    override fun pick() = picker.pick()
    override fun destination(chat: AgentChat, name: String, current: () -> Boolean) {
        if (name == "terminal" && terminal.available && active() && current()) {
            terminal.open(chat.cwd, { active() && current() })
        }
    }

    @Composable
    override fun Candidates(
        chat: AgentChat, backend: AgentBackendInfo?, field: TextFieldState, query: String,
        allowDefault: Boolean, current: () -> Boolean, run: (String, Boolean) -> Unit,
    ) {
        val terminalSupported = terminal.available
        val catalog = remember(chat.backendId, chat.key, chat.capabilities, chat.hasContextInfo,
            chat.hasUsageInfo, backend, terminalSupported) {
            agentCommands(strings, chat, backend, terminalSupported)
        }
        val commands = withAgentAlias(strings, catalog, query)
        // Identical rows in the next session must not inherit a pending click or keyboard selection.
        androidx.compose.runtime.key(field, chat.draftKey, chat.activity.attachment, chat.activity.inputTurn, chat.activity.visit) {
            // Preserve the selected command on a live catalog update, but retire the old callbacks.
            val listing = androidx.compose.runtime.key(commands) { rememberCoroutineScope() }
            ComposerCandidates(picker, model, null, field, strings, query, commands, true,
                agentCurrent = { listing.isActive && active() && current() }, allowDefault = allowDefault) { name ->
                val command = commands.firstOrNull { it.name == name } ?: return@ComposerCandidates
                run(name, command.app)
            }
        }
    }
}

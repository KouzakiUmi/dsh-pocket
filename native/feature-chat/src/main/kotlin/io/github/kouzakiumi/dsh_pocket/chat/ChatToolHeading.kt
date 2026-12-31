// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
// ToolGlyphs and ToolView from 2.3.25. Glyph numbers use the original DSH icon font.
package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.design.ToolTone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import org.json.JSONObject

internal data class ToolHeading(val label: String, val icon: Int, val tone: ToolTone)
fun chatToolLabel(name: String, s: L10n, arguments: String) = toolHeading(name, s, arguments).label

/** The same aliases are used by live Agent rows and by tool headings outside a transcript. */
fun chatToolName(name: String, displayKey: String? = null): String = when (name) {
    "Bash", "PowerShell", "execute", "exec_command", "shell_command" -> "bash"
    "shell", "user_shell" -> when (displayKey) {
        "tool-name-read" -> "read"
        "tool-name-grep" -> "grep"
        "tool-name-glob" -> "glob"
        else -> "bash"
    }
    "Read", "read_file" -> "read"
    "Write", "write_file" -> "write"
    "Edit", "MultiEdit", "NotebookEdit", "edit_file" -> "edit"
    "Glob" -> "glob"
    "Grep", "search" -> "grep"
    "WebFetch", "fetch" -> "web_fetch"
    "WebSearch" -> "web_search"
    "Agent", "Task", "collab_agent" -> "subagent"
    "TodoWrite", "update_steps" -> "todo_write"
    "AskUserQuestion" -> "ask_user_question"
    "Skill" -> "skill"
    "view_image" -> "read_image"
    else -> name
}

internal fun toolHeading(name: String, s: L10n, arguments: String): ToolHeading = when (chatToolName(name)) {
    "bash" -> ToolHeading(s.botsGlyphRun, 0xe04d, ToolTone.terminal)
    "pwsh" -> ToolHeading(s.botsGlyphRun, 0xe04d, ToolTone.terminal)
    "job_output" -> ToolHeading(s.botsGlyphJobOutput, 0xe0a7, ToolTone.terminal)
    "enter_worktree" -> ToolHeading(s.coreEnterWorktree, 0xe01c, ToolTone.edit)
    "exit_worktree" -> ToolHeading(s.coreExitWorktree, 0xe01c, ToolTone.edit)
    "user_terminal_read" -> ToolHeading(s.coreReadUserTerminal, 0xe04d, ToolTone.terminal)
    "user_terminal_list" -> ToolHeading(s.coreListUserTerminals, 0xe04d, ToolTone.terminal)
    "job_list" -> ToolHeading(s.botsGlyphJobs, 0xe0a7, ToolTone.terminal)
    "job_kill" -> ToolHeading(s.botsGlyphStopJob, 0xe0a7, ToolTone.terminal)
    "read" -> ToolHeading(s.botsGlyphRead, 0xe04c, ToolTone.read)
    "document_render" -> ToolHeading(s.activityDocumentRender, 0xe04c, ToolTone.read)
    "document_convert" -> ToolHeading(s.activityDocumentConvert, 0xe04c, ToolTone.edit)
    "document_recalculate" -> ToolHeading(s.activityDocumentRecalculate, 0xe04c, ToolTone.edit)
    "read_image" -> ToolHeading(s.botsGlyphImage, 0xe01d, ToolTone.read)
    "present" -> ToolHeading(s.botsGlyphDeliver, 0xe09d, ToolTone.read)
    "write" -> ToolHeading(s.botsGlyphWrite, 0xe025, ToolTone.edit)
    "edit" -> ToolHeading(s.commonEdit, 0xe025, ToolTone.edit)
    "apply_patch" -> ToolHeading(s.commonEdit, 0xe025, ToolTone.edit)
    "str_replace_editor" -> ToolHeading(when (runCatching { JSONObject(arguments).optString("command") }.getOrNull()) {
        "view" -> s.activityToolRead
        "create" -> s.activityToolWrite
        else -> s.commonEdit
    }, 0xe025, ToolTone.edit)
    "grep" -> ToolHeading(s.botsGlyphSearch, 0xe03a, ToolTone.search)
    "glob" -> ToolHeading(s.botsGlyphFindFiles, 0xe01c, ToolTone.search)
    "web_fetch" -> ToolHeading(s.botsGlyphOpenWeb, 0xe07c, ToolTone.web)
    "web_search" -> ToolHeading(s.botsGlyphWebSearch, 0xe0ab, ToolTone.web)
    "subagent" -> ToolHeading(s.botsGlyphSubagent, 0xe0a3, ToolTone.agent)
    "subagent_fork" -> ToolHeading(s.teamToolFork, 0xe0a3, ToolTone.agent)
    "list_agents" -> ToolHeading(s.teamToolList, 0xe0a3, ToolTone.agent)
    "wait_agent" -> ToolHeading(s.teamToolWait, 0xe0a3, ToolTone.agent)
    "team_task_create", "TaskCreate" -> ToolHeading(s.teamToolCreate, 0xe0c9, ToolTone.agent)
    "team_task_list", "TaskList" -> ToolHeading(s.teamToolBoard, 0xe0c9, ToolTone.agent)
    "team_task_get", "TaskGet" -> ToolHeading(s.teamToolGet, 0xe0c9, ToolTone.agent)
    "team_task_update", "TaskUpdate" -> ToolHeading(s.teamToolUpdate, 0xe0c9, ToolTone.agent)
    "send_message", "SendMessage" -> ToolHeading(s.botsGlyphMessageAgent, 0xe0a3, ToolTone.agent)
    "interrupt_agent" -> ToolHeading(s.botsGlyphInterruptAgent, 0xe0a3, ToolTone.agent)
    "list_subagent_models" -> ToolHeading(s.botsGlyphListModels, 0xe0b4, ToolTone.agent)
    "workflow" -> ToolHeading(s.botsGlyphWorkflow, 0xe0a4, ToolTone.agent)
    "ralph" -> ToolHeading(s.botsGlyphLoop, 0xe0a4, ToolTone.agent)
    "skill" -> ToolHeading(s.botsGlyphSkill, 0xe0a2, ToolTone.agent)
    "todo_write" -> ToolHeading(s.botsGlyphTodo, 0xe02a, ToolTone.plan)
    "create_goal" -> ToolHeading(s.botsGlyphSetGoal, 0xe0a5, ToolTone.plan)
    "get_goal" -> ToolHeading(s.botsGlyphViewGoal, 0xe0a5, ToolTone.plan)
    "update_goal" -> ToolHeading(s.botsGlyphUpdateGoal, 0xe0a5, ToolTone.plan)
    "timeline_tree" -> ToolHeading(s.timelineChooseTree, 0xe02a, ToolTone.plan)
    "timeline_tasks" -> ToolHeading(s.timelineUpdateTasks, 0xe02a, ToolTone.plan)
    "timeline_pull" -> ToolHeading(s.timelineNextWork, 0xe02a, ToolTone.plan)
    "timeline_read" -> ToolHeading(s.timelineReadPlan, 0xe02a, ToolTone.plan)
    "timeline_reply" -> ToolHeading(s.timelineReply, 0xe02a, ToolTone.plan)
    "ask_user_question" -> ToolHeading(s.botsGlyphAsk, 0xe063, ToolTone.plan)
    "session_search" -> ToolHeading(s.coreToolSessionSearch, 0xe03a, ToolTone.search)
    "session_event_search" -> ToolHeading(s.coreToolSessionSearch, 0xe03a, ToolTone.search)
    "session_trace" -> ToolHeading(s.coreToolSessionTrace, 0xe04c, ToolTone.read)
    "session_event_trace" -> ToolHeading(s.coreToolSessionTrace, 0xe04c, ToolTone.read)
    "session_event_read" -> ToolHeading(s.coreToolSessionRead, 0xe04c, ToolTone.read)
    "session_send_message" -> ToolHeading(s.coreToolSessionSend, 0xe0a3, ToolTone.agent)
    "cordis_inspect" -> ToolHeading(s.coreToolInspect, 0xe0a0, ToolTone.read)
    "change_host" -> ToolHeading(s.coreToolHost, 0xe0b4, ToolTone.neutral)
    "peers" -> ToolHeading(s.peersToolList, 0xe0a3, ToolTone.agent)
    "peers_send" -> ToolHeading(s.peersToolSend, 0xe0a3, ToolTone.agent)
    "peers_wait" -> ToolHeading(s.peersToolWait, 0xe0a3, ToolTone.agent)
    "peers_read" -> ToolHeading(s.peersToolRead, 0xe0a3, ToolTone.agent)
    "peers_work" -> ToolHeading(s.peersWorkLook, 0xe0a3, ToolTone.agent)
    else -> if (name.startsWith("mcp__")) ToolHeading(name.substringAfterLast("__"), 0xe0a0, ToolTone.neutral)
        else ToolHeading(name, 0xe0b4, ToolTone.neutral)
}

private const val SANDBOX_UNAVAILABLE = "no sandbox backend is usable"
private const val INCOMPLETE_SEARCH = "(Incomplete result: ripgrep reported an error for part of this search"

internal class ToolOutput(item: ToolChatItem) {
    private val canonical = chatToolName(item.name)
    private val raw = item.resultText
    val blocked = item.status == ToolStatus.FAILED &&
        (SANDBOX_UNAVAILABLE in raw || item.failure?.reason?.contains(SANDBOX_UNAVAILABLE) == true)
    val incomplete = item.status == ToolStatus.SUCCEEDED && canonical in setOf("grep", "glob") &&
        INCOMPLETE_SEARCH in raw
    val text = if (incomplete) {
        val from = raw.indexOf(INCOMPLETE_SEARCH)
        val until = raw.indexOf(')', from)
        (raw.take(from) + if (until < 0) "" else raw.substring(until + 1)).trimEnd()
    } else raw
    val code = canonical in setOf("bash", "pwsh", "read", "write", "edit", "apply_patch", "str_replace_editor",
        "read_image", "grep", "glob", "job_output", "job_kill")
}

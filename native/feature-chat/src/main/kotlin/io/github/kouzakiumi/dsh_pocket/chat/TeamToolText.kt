// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import org.json.JSONArray
import org.json.JSONObject

private val teamTools = setOf("subagent", "subagent_fork", "send_message", "interrupt_agent", "list_agents",
    "wait_agent", "team_task_list", "team_task_create", "team_task_update", "team_task_get")
private val capacity = Regex("""^Subagent capacity: running=(\d+), limit=(\d+)$""")
private val agentRow = Regex("""^(.+?) \[(running|inactive|corrupt|unsupported|unavailable)](?: — (.*))?$""")

private fun JSONObject.str(key: String) = opt(key) as? String
private fun JSONObject.whole(key: String) = when (val value = opt(key)) {
    is Int, is Long -> (value as Number).toLong()
    else -> null
}
private fun JSONArray.strings() = (0 until length()).mapNotNull { opt(it) as? String }
private fun decodeTeam(text: String) = if (text.length > 512 * 1024 || !text.trimStart().startsWith('{')) null
    else runCatching { JSONObject(text) }.getOrNull()

/** 2.3.25 team_tool_display.dart. This is a historical receipt, including deleted tasks.
 * The current team board cannot supply revision and paging data for an earlier call. */
internal fun teamToolText(item: ToolChatItem, s: L10n): LocalizedToolText? {
    val canonical = chatToolName(item.name)
    if (canonical !in teamTools) return null
    fun status(value: String) = when (value) {
        "pending" -> s.botsTodo
        "in_progress" -> s.commonInProgress
        "completed" -> s.commonCompleted
        "deleted" -> s.teamToolDeleted
        "running" -> s.commonRunning
        "inactive" -> s.stateNotRunning
        "corrupt" -> s.teamToolCorrupt
        "unsupported" -> s.teamToolUnsupported
        "unavailable" -> s.teamToolUnavailable
        else -> value
    }
    fun action(value: String) = when (value) {
        "claim" -> s.teamToolClaim
        "release" -> s.teamToolRelease
        "edit" -> s.teamToolEdit
        "set_dependencies" -> s.teamToolDependencies
        "complete" -> s.teamToolComplete
        "reopen" -> s.teamToolReopen
        "reassign" -> s.teamToolReassign
        "delete" -> s.teamToolDelete
        else -> value
    }
    fun task(row: JSONObject): Pair<String, String>? {
        val id = row.str("id")?.takeIf(String::isNotEmpty) ?: return null
        val subject = row.str("subject") ?: return null
        val phase = row.str("status") ?: return null
        val line = subject + " · " + status(phase)
        return line to buildList<String> {
            add("$id · $line")
            row.str("description")?.takeIf(String::isNotEmpty)?.let { add(it) }
            add(s.botsOwner + " · " + (row.str("ownerName") ?: s.botsUnassigned))
            if (phase == "pending") add(if (row.opt("ready") == true) s.teamToolReady else s.teamToolBlocked)
            fun values(label: String, key: String) {
                val items = row.optJSONArray(key)?.strings().orEmpty()
                if (items.isNotEmpty()) add(label + " · " + items.joinToString())
            }
            values(s.botsDependencies, "blockedBy")
            values(s.botsWriteScopes, "writeScopes")
            for (warning in row.optJSONArray("writeScopeWarnings")?.strings().orEmpty())
                add(s.botsWriteOverlap + " · " + warning)
            add(s.teamToolRevision + " · " + (row.whole("revision") ?: 0))
        }.joinToString("\n")
    }
    val args = decodeTeam(item.arguments)
    val input = buildList<String> {
        if (args == null) return@buildList
        fun field(label: String, value: Any?) {
            val text = when (value) {
                is String, is Number, is Boolean -> value.toString()
                is JSONArray -> value.strings().joinToString()
                else -> null
            }
            if (!text.isNullOrEmpty()) add("$label · $text")
        }
        field(s.teamToolName, args.str("name"))
        field(s.teamToolTarget, args.str("agent") ?: args.str("agent_id"))
        field(s.botsTaskId, args.opt("task_id"))
        field(s.teamToolPrompt, args.str("description"))
        field(s.teamToolPrompt, args.str("prompt"))
        field(s.botsMessages, args.str("message"))
        field(s.botsTasks, args.str("subject"))
        field(s.teamToolTaskAction, args.str("action")?.let(::action))
        field(s.commonStatus, args.str("status")?.let(::status))
        field(s.botsOwner, args.str("owner"))
        (args.opt("unowned") as? Boolean)?.let { field(s.botsOwner, if (it) s.botsUnassigned else s.teamToolOwned) }
        (args.opt("ready") as? Boolean)?.let { add(if (it) s.teamToolReady else s.teamToolBlocked) }
        field(s.botsDependencies, args.opt("blocked_by"))
        field(s.botsWriteScopes, args.opt("write_scopes"))
        field(s.teamToolRevision, args.whole("expected_revision"))
        args.whole("timeout_ms")?.let { field(s.teamToolWindow, "$it ms") }
        field(s.teamToolNext, args.whole("cursor"))
        field(s.teamToolSize, args.whole("limit"))
        for (key in listOf("provider", "model", "reasoning_effort", "agent_preset", "preset")) field(key, args.str(key))
    }
    var headline = listOf("subject", "agent", "agent_id", "description", "task_id").firstNotNullOfOrNull { args?.str(it) }
    var result = ""
    if (item.status == ToolStatus.SUCCEEDED) {
        val text = item.resultText.trim()
        when {
            canonical == "list_agents" && text.length <= 512 * 1024 -> {
                val lines = text.lineSequence().iterator()
                val cap = capacity.matchEntire(lines.next())?.groupValues
                val running = cap?.get(1)?.toLongOrNull()
                val limit = cap?.get(2)?.toLongOrNull()
                if (running != null && limit != null) {
                    val title = s.teamToolCapacity(running, limit)
                    headline = title
                    result = buildString {
                        append(title)
                        for (line in lines) {
                            val match = agentRow.matchEntire(line)?.groupValues
                            append('\n')
                            if (match == null) append(line)
                            else append(listOf(match[1], status(match[2]), match[3]).filter(String::isNotEmpty).joinToString(" · "))
                        }
                    }
                }
            }
            canonical.startsWith("team_task_") || canonical == "wait_agent" -> {
                val body = decodeTeam(text)
                val rows = body?.optJSONArray("tasks")
                val timeout = body?.opt("timedOut") as? Boolean
                if (canonical == "wait_agent" && timeout != null) {
                    result = if (timeout) s.teamToolTimedOut else s.teamToolPendingInput
                    headline = result
                } else if (canonical == "team_task_list" && body != null && rows != null) {
                    val tasks = (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.let(::task)?.second }
                    if (tasks.size == rows.length()) {
                        headline = s.teamToolCount(tasks.size.toLong())
                        result = buildList {
                            if (tasks.isEmpty()) add(s.botsNoTasks)
                            addAll(tasks)
                            body.whole("nextCursor")?.let { add(s.teamToolCursor(it)) }
                        }.joinToString("\n\n")
                    }
                } else if (body != null) task(body)?.let { (title, output) ->
                    headline = title
                    result = output
                }
            }
            else -> {
                val name = when (val meta = item.meta) {
                    is Map<*, *> -> if (meta["kind"] == "activation") meta["name"] as? String else null
                    is JSONObject -> if (meta.str("kind") == "activation") meta.str("name") else null
                    else -> null
                }
                if (!name.isNullOrBlank()) {
                    headline = name
                    result = s.teamToolName + " · " + name
                }
            }
        }
    }
    return LocalizedToolText(toolHeading(item.name, s, item.arguments).label, input.joinToString("\n"), result, null,
        headline?.lineSequence()?.firstOrNull()?.take(512) ?: chatToolSummary(item).detail.orEmpty(),
        omitEmptyArguments = args?.length() == 0)
}

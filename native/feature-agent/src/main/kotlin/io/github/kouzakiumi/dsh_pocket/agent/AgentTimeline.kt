package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.chat.AgentTurnBoundary
import io.github.kouzakiumi.dsh_pocket.chat.AgentShellInput
import io.github.kouzakiumi.dsh_pocket.chat.chatToolName
import io.github.kouzakiumi.dsh_pocket.chat.commandText
import io.github.kouzakiumi.dsh_pocket.chat.chatPatchPaths
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentHostPrompt
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentStallPrompt
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatCommandNothingToCompact
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCost
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPermissionDecision
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImagePart
import io.github.kouzakiumi.dsh_pocket.nativeclient.NoticeChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeProgressTodo
import io.github.kouzakiumi.dsh_pocket.nativeclient.TextPart
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** One choice a backend offers for a permission; [kind] is `allow-once`, `allow-always` or `reject`. */
data class AgentPermissionChoice(val id: String, val kind: String, val label: String?)

data class AgentPermissionRequest(
    val requestId: String,
    val title: String,
    /** The command, path or reason the permission is about. */
    val detail: String?,
    val choices: List<AgentPermissionChoice>,
    val ticket: AgentWorkId = AgentWorkId(),
    /** Older Hosts omit options. An unreadable list must not acquire those default grants. */
    val defaultChoices: Boolean = choices.isEmpty(),
    val description: String? = null,
    val reason: String? = null,
    val displayReason: Map<String, String> = emptyMap(),
    /** True only for a command field of an identified terminal tool. */
    val command: Boolean = false,
    /** Pi sends extension dialogs over ACP permissions. These choices grant no access. */
    val piQuestion: Boolean = false,
)

private fun permissionToolName(name: String) = when (name) {
    "Bash", "PowerShell", "execute", "shell", "user_shell", "exec_command", "shell_command" -> "bash"
    "Write" -> "write"
    "Read" -> "read"
    "Edit", "MultiEdit", "NotebookEdit" -> "edit"
    "WebSearch" -> "web_search"
    "WebFetch", "fetch" -> "web_fetch"
    else -> name
}

private class PermissionDetail(val text: String, val command: Boolean = false)

/** Never use the truncated one-line tool summary as the command a person is authorizing. */
private fun JsonObject.permissionDetail(name: String?): PermissionDetail? {
    if (name == "apply_patch") {
        text("input")?.let { patch ->
            val paths = chatPatchPaths(patch)
            if (paths.isNotEmpty()) return PermissionDetail(paths.joinToString("\n"))
        }
    }
    val command = commandText(this["command"] ?: this["cmd"] ?: (this["argv"] as? JsonArray))
    if (command != null && name != null && chatToolName(name) in setOf("bash", "pwsh")) {
        return PermissionDetail(command, true)
    }
    return listOf("file_path", "notebook_path", "path", "url", "query", "pattern")
        .firstNotNullOfOrNull { text(it)?.takeIf(String::isNotBlank) }
        ?.let { PermissionDetail(it) } ?: command?.let { PermissionDetail(it) }
}

private fun AgentPermissionRequest.withToolContext(
    tool: ToolChatItem,
    previous: AgentPermissionRequest = this,
): AgentPermissionRequest {
    val args = if (tool.arguments.trimEnd().endsWith('}')) {
        runCatching { Json.parseToJsonElement(tool.arguments) as? JsonObject }.getOrNull()
    } else null
    val input = args?.permissionDetail(tool.name)
    val next = copy(
        title = permissionToolName(tool.name.ifBlank { title }),
        detail = input?.text ?: detail,
        command = input?.command ?: command,
        description = args?.text("description")?.takeIf(String::isNotBlank) ?: description,
        ticket = previous.ticket,
    )
    // A late tool.call can reveal the command while the confirmation is showing. Require
    // a fresh tap if what is being approved changed, but keep the ticket on identical replays.
    return if (next == previous) previous else next.copy(ticket = AgentWorkId())
}

/** Only unambiguous backend choices are actionable. Refusal remains possible on malformed requests. */
internal fun permissionChoices(request: AgentPermissionRequest): List<Pair<AgentPermissionDecision, String?>> {
    if (!request.piQuestion && request.choices.isEmpty() && request.defaultChoices) {
        return listOf(AgentPermissionDecision.ALLOW_ONCE to null, AgentPermissionDecision.REJECT to null)
    }
    val ids = request.choices.groupingBy { it.id }.eachCount()
    val offered = request.choices.mapNotNull { choice ->
        if (choice.id.isBlank() || ids[choice.id] != 1) return@mapNotNull null
        if (request.piQuestion && (choice.label.isNullOrBlank() || choice.kind == "allow-always")) return@mapNotNull null
        AgentPermissionDecision.entries.firstOrNull { it.wire == choice.kind }?.let { it to choice.id }
    }
    return if (offered.any { it.first == AgentPermissionDecision.REJECT }) offered
    else offered + (AgentPermissionDecision.REJECT to null)
}

data class AgentQuestionOption(val label: String, val description: String?)
data class AgentPlanReview(val approve: String?, val alternatives: List<String>, val decline: String?)

data class AgentQuestionItem(
    val question: String,
    val header: String?,
    val detail: String?,
    val options: List<AgentQuestionOption>,
    val multiSelect: Boolean,
)

data class AgentQuestionRequest(
    val requestId: String,
    val questions: List<AgentQuestionItem>,
    /** A key or code that must be masked. */
    val secret: Boolean,
    val link: String?,
    val allowsFreeText: Boolean,
    /** Authentication and plan review have their own controls, even with a single prompt. */
    val dedicated: Boolean = false,
    val planReview: AgentPlanReview? = null,
    val ticket: AgentWorkId = AgentWorkId(),
)

/** A plan the agent put up for approval; [open] while its review card still waits. */
data class AgentPlan(
    val id: String,
    val text: String,
    val time: Long?,
    val open: Boolean = true,
)

/** An immutable view of one session's log. */
data class AgentTimelineSnapshot(
    val items: List<ChatItem> = emptyList(),
    val permissions: List<AgentPermissionRequest> = emptyList(),
    val questions: List<AgentQuestionRequest> = emptyList(),
    val title: String? = null,
    val running: Boolean = false,
    val tasks: List<AgentTask> = emptyList(),
    val lanes: List<AgentLane> = emptyList(),
    val usage: AgentUsage = AgentUsage(),
    val queue: List<AgentQueued> = emptyList(),
    val goal: AgentGoal? = null,
    val todos: List<NativeProgressTodo> = emptyList(),
    val turns: List<AgentTurnBoundary> = emptyList(),
    val plans: List<AgentPlan> = emptyList(),
    val relays: List<AgentRelay> = emptyList(),
    /** The exact warning still owned by this transcript, never just its reusable row id. */
    internal val stall: NoticeChatItem? = null,
    /** Session metadata, never a model response or evidence of a running turn. */
    val startupInfo: String? = null,
) {
    internal val awaitingApproval get() = permissions.any { !it.piQuestion }
    internal val awaitingAnswer get() = questions.isNotEmpty() || permissions.any { it.piQuestion }

    val composerQuestion: AgentQuestionRequest?
        get() = questions.singleOrNull()?.takeIf {
            permissions.isEmpty() && it.questions.size == 1 && it.allowsFreeText &&
                !it.dedicated && !it.secret && it.link == null
        }
}

private const val TOOL_OUTPUT_TAIL = 4096
private const val STALL = "codex-model-stalled"
private const val STALL_ROW = "notice:$STALL"
private const val PI_EMPTY_COMPACT = "Internal error: pi compact failed: Nothing to compact (session too small)"
// The bundled Codex adapter validates the 0.177 release line. Never hide prerelease or unknown versions.
private val stableCodex = Regex("""0[.](\d+)[.]\d+""")

/**
 * Folds agent events into chat rows and session activity, after Dart `AgentTranscript`.
 * A lane has its own rows. Lifecycle events and routing belong to the root alone.
 */
class AgentTimeline(private val lane: Boolean = false, private val strings: L10n? = null) {
    private var newerCodexRelease = false
    private var activity = if (lane) null else AgentActivityLog()
    private val rows = LinkedHashMap<String, ChatItem>()
    private val turns = mutableListOf<AgentTurnBoundary>()
    private var turnView: List<AgentTurnBoundary>? = null
    private val openTurn get() = turns.lastOrNull()?.takeIf { it.endSeq == null }
    private val permissions = LinkedHashMap<String, AgentPermissionRequest>()
    private data class PermissionCall(val id: String, val prompt: AgentPermissionRequest)
    private val permissionCalls = HashMap<String, PermissionCall>()
    // A display title can be a filename in place of a command. Keep any different original
    // input for a permission arriving after the tool, just as for one arriving before it.
    private val toolInputs = HashMap<String, ToolChatItem>()
    private val questions = LinkedHashMap<String, AgentQuestionRequest>()
    private val plans = LinkedHashMap<String, AgentPlan>()
    private val stoppedTurns = mutableSetOf<Int>()
    private var title: String? = null
    private var startupInfo: String? = null
    // ACP can echo an error as the very next, unkeyed notice, even in another feed batch.
    private data class TurnError(val turn: Int?, val message: String)
    private var pendingErrorEcho: TurnError? = null
    private var status = "idle"
    private var cursor = 0
    /** Count only accepted root boundaries. A late end for another turn is ignored above the fold. */
    internal var turnRevision = 0L
        private set

    fun reset() {
        newerCodexRelease = false
        if (!lane) activity = AgentActivityLog()
        rows.clear()
        turns.clear()
        turnView = null
        permissions.clear()
        permissionCalls.clear()
        toolInputs.clear()
        questions.clear()
        plans.clear()
        stoppedTurns.clear()
        title = null
        startupInfo = null
        pendingErrorEcho = null
        status = "idle"
        cursor = 0
    }

    fun apply(events: List<JsonObject>, backendId: String? = null) {
        var index = 0
        while (index < events.size) {
            val event = events[index]
            val log = activity
            if (log != null && event.text("type") == "task.output" && event.text("parentCallId") == null) {
                pendingErrorEcho = null
                index = log.output(events, index)
            } else {
                applyOne(event, backendId)
                index++
            }
        }
    }

    internal fun cost(report: AgentSessionCost?) {
        activity?.cost(report)
    }

    private val stall get() = (rows[STALL_ROW] as? NoticeChatItem)?.takeIf { it.kind == STALL }

    internal fun retireStall() {
        if (stall != null) rows.remove(STALL_ROW)
    }

    fun snapshot() = AgentTimelineSnapshot(
        items = rows.values.toList(),
        stall = stall.takeUnless { lane },
        turns = turnView ?: turns.toList().also { turnView = it },
        permissions = permissions.values.toList(),
        questions = questions.values.toList(),
        title = title,
        startupInfo = startupInfo,
        running = status == "running" || status == "requires-action",
        tasks = activity?.tasks.orEmpty(),
        lanes = activity?.lanes.orEmpty(),
        usage = activity?.usage ?: AgentUsage(),
        queue = activity?.queue.orEmpty(),
        goal = activity?.goal,
        todos = activity?.todos.orEmpty(),
        plans = plans.values.toList(),
        relays = activity?.relays.orEmpty(),
    )

    internal fun applyOne(event: JsonObject, backendId: String? = null) {
        val echo = pendingErrorEcho
        pendingErrorEcho = null
        val type = event.text("type") ?: return
        val parent = event.text("parentCallId")
        if (!lane && !type.startsWith("subagent.") && parent != null) {
            activity?.child(parent, event)
            return
        }
        // A late end for a previous turn must not settle the current draft or usage.
        if (type == "turn.end") {
            val number = event.turnNumber()
            val current = openTurn
            if (current != null && number != null && number != current.turn) return
        }
        activity?.apply(type, event)
        when (type) {
            "turn.start", "turn.end" -> {
                turnRevision++
                retireStall()
            }
            "assistant.delta", "assistant.message", "tool.call" -> retireStall()
            "session.status" -> if (event.text("status") in listOf("idle", "disposed")) retireStall()
        }
        when (type) {
            "session.ready" -> {
                startupInfo = event.text("startupInfo")?.take(8192)?.trim()?.let { text ->
                    if (text.substringAfterLast('\n').trim() == "---") text.substringBeforeLast('\n', "").trimEnd()
                    else text
                }?.takeIf { it.isNotEmpty() }
                event.text("title")?.takeIf { it.isNotEmpty() }?.let { title = it }
                event.text("backendVersion")?.let { version ->
                    newerCodexRelease = (stableCodex.matchEntire(version)?.groupValues?.get(1)?.toIntOrNull() ?: 0) > 177
                }
            }
            "session.title" -> title = event.text("title")
            "session.reset" -> reset()
            "session.status" -> status = event.text("status") ?: status
            "turn.start" -> {
                val number = event.turnNumber() ?: ((turns.lastOrNull()?.turn ?: 0) + 1)
                turns.add(AgentTurnBoundary(number, ++cursor, event.long("time") ?: System.currentTimeMillis()))
                turnView = null
                markRunning()
            }
            "turn.cancel.request" -> event.turnNumber()?.let(stoppedTurns::add)
            "turn.end" -> {
                val turn = openTurn
                val endingTurn = event.turnNumber() ?: turn?.turn
                val requested = endingTurn != null && stoppedTurns.remove(endingTurn)
                val reason = event["reason"]
                val reasonObj = reason as? JsonObject
                // The Agent protocol defaults a bare turn.end to completed. An idle
                // status or a page beginning halfway through a turn is insufficient.
                val rawKind = when {
                    reason == null || (reasonObj != null && "kind" !in reasonObj) -> "completed"
                    else -> reasonObj?.text("kind")
                }
                val stopped = rawKind == "aborted" || (rawKind == "interrupted" && requested)
                val otherLabel = if (rawKind == "other") agentHostPrompt(reasonObj?.text("label").orEmpty(), strings) else ""
                val emptyCompact = backendId == "acp:pi" && rawKind == "error" && reasonObj?.text("message") == PI_EMPTY_COMPACT
                val finalKind = when {
                    emptyCompact -> "completed"
                    stopped -> "aborted"
                    rawKind == "other" && "max" in otherLabel.lowercase() -> "max-tokens"
                    else -> rawKind
                }
                turnEnd(reasonObj, if (emptyCompact) finalKind else rawKind, stopped, otherLabel, finalKind)
                if (emptyCompact) notice("info", (strings ?: L10n.forTag("en")).chatCommandNothingToCompact)
                if (rawKind == "error") {
                    reasonObj?.text("message")?.takeIf { it.isNotBlank() }?.let {
                        pendingErrorEcho = TurnError(endingTurn, it)
                    }
                }
                if (turn != null) {
                    turns[turns.lastIndex] = turn.copy(
                        endSeq = ++cursor, end = event.long("time") ?: System.currentTimeMillis(),
                        reason = finalKind,
                    )
                    turnView = null
                }
            }
            "user.message" -> userMessage(event)
            "assistant.attempt.start" -> {
                draft(event)
                markRunning()
            }
            "assistant.delta" -> delta(event)
            "assistant.message" -> assistantMessage(event)
            "assistant.attempt.end" -> {
                val key = "a:" + event.text("attemptId").orEmpty()
                val row = rows[key] as? AssistantChatItem
                if (row?.streaming == true && event.text("outcome") != "committed") rows.remove(key)
            }
            "tool.call" -> toolCall(event)
            "tool.output" -> updateTool(event.text("callId")) { tool ->
                if (tool.status != ToolStatus.RUNNING) {
                    tool
                } else {
                    markRunning()
                    val piece = event.text("text").orEmpty().takeLast(TOOL_OUTPUT_TAIL)
                    val text = tool.resultText.takeLast(TOOL_OUTPUT_TAIL - piece.length) + piece
                    tool.with(text = text.dropWhile { it.isLowSurrogate() })
                }
            }
            "tool.result" -> toolResult(event)
            "permission.request" -> permission(event["request"] as? JsonObject ?: return, backendId)
            "permission.settled" -> {
                val id = event.text("requestId") ?: return
                permissions.remove(id)
                val rejected = event.text("outcome").let { it == "rejected" || it == "cancelled" }
                updateTool(permissionCalls.remove(id)?.id) { tool ->
                    if (tool.status != ToolStatus.AWAITING_APPROVAL) {
                        tool
                    } else {
                        tool.with(status = if (rejected) ToolStatus.DENIED else ToolStatus.RUNNING)
                    }
                }
            }
            "question.request" -> question(event["request"] as? JsonObject ?: return, event.long("time"))
            "question.settled" -> {
                val id = event.text("requestId")
                questions.remove(id)
                if (id != null) plans[id]?.let { plans[id] = it.copy(open = false) }
            }
            "notice" -> {
                val level = event.text("level")
                if (level == "error" || level == "warning" || level == "info") {
                    val key = event.text("key")
                    val text = event.text("text").orEmpty()
                    when {
                        level == "error" && key == null && echo != null && echo.message == text &&
                            ("turn" !in event || event.turnNumber() == echo.turn) -> return
                        level == "warning" && key == "codex-drift" && newerCodexRelease -> return
                        level == "warning" && key == STALL -> notice(STALL, agentStallPrompt(text, strings), STALL_ROW)
                        else -> notice(level, agentHostPrompt(text, strings), key?.let { "notice:$it" })
                    }
                }
            }
        }
    }

    private fun markRunning() {
        if (status == "idle") status = "running"
    }

    private fun JsonObject.turnNumber() = long("turn")?.takeIf { it in 0L..Int.MAX_VALUE.toLong() }?.toInt()

    private fun notice(kind: String, text: String, key: String? = null) {
        val existing = key?.let { rows[it] as? NoticeChatItem }
        val seq = existing?.seq ?: ++cursor
        rows[key ?: "n:$seq"] = NoticeChatItem(seq, kind, text)
    }

    private fun turnEnd(reason: JsonObject?, rawKind: String?, stopped: Boolean, otherLabel: String, finalKind: String?) {
        if (status == "running" || status == "requires-action") status = "idle"
        for ((key, row) in rows.entries.toList()) {
            if (row is AssistantChatItem && row.streaming) {
                rows[key] = row.with(streaming = false, interrupted = true)
            }
        }
        when (rawKind) {
            "error" -> notice("error", agentHostPrompt(reason?.text("message").orEmpty(), strings))
            "interrupted", "aborted" -> notice(if (stopped) "aborted" else "interrupted", "")
            "blocked" -> notice("blocked", agentHostPrompt(reason?.text("detail").orEmpty(), strings))
            "other" -> notice(if (finalKind == "max-tokens") "max-tokens" else "error", otherLabel)
        }
    }

    private fun userMessage(event: JsonObject) {
        val source = event.text("source") ?: "user"
        val text = event.text("text").orEmpty()
        when (source) {
            "injected", "goal", "notification", "compaction" -> return
            "command-output" -> {
                notice("info", text)
                return
            }
        }
        val id = event.text("id").orEmpty()
        val seq = ++cursor
        val key = if (id.isEmpty()) "u#$seq" else "u:$id"
        val previous = rows[key] as? UserChatItem
        val sender = event.text("sender")
        rows[key] = UserChatItem(
            seq = previous?.seq ?: seq,
            time = event.long("time") ?: 0,
            text = if (sender == null) text else "**$sender**\n\n$text",
            images = event.images().ifEmpty { previous?.images.orEmpty() },
            files = emptyList(),
            requestId = id.ifEmpty { null },
            sourceKind = source,
            canRestoreText = source == "user" && sender == null && !id.startsWith("peer-") &&
                text.isNotBlank() && previous?.canRestoreText != false &&
                (event["images"] as? JsonArray).isNullOrEmpty() && (event["files"] as? JsonArray).isNullOrEmpty() &&
                (event["attachments"] as? JsonArray).isNullOrEmpty() &&
                (event["blocks"] as? JsonArray).orEmpty().all { (it as? JsonObject)?.text("type") == "text" } &&
                // AgentOperations.putFile returns paths embedded in the text, not replayable attachments.
                text.lineSequence().none { it.startsWith("Attached file: ") },
        )
    }

    private fun draft(event: JsonObject): String {
        val attempt = event.text("attemptId").orEmpty()
        val key = "a:$attempt"
        if (key !in rows) {
            rows[key] = AssistantChatItem(id = "d$attempt", text = "", reasoning = "", streaming = true,
                turn = event.turnNumber() ?: openTurn?.turn, rowKey = key)
        }
        return key
    }

    private fun delta(event: JsonObject) {
        val delta = event["delta"] as? JsonObject ?: return
        val piece = delta.text("text").orEmpty()
        when (delta.text("kind")) {
            "text" -> {
                val key = draft(event)
                val row = rows[key] as? AssistantChatItem ?: return
                if (row.streaming) rows[key] = row.with(text = row.text + piece)
            }
            "reasoning" -> {
                val key = draft(event)
                val row = rows[key] as? AssistantChatItem ?: return
                if (row.streaming) rows[key] = row.with(reasoning = row.reasoning + piece)
            }
            else -> return
        }
        markRunning()
    }

    private fun assistantMessage(event: JsonObject) {
        val key = draft(event)
        val previous = rows[key] as? AssistantChatItem
        val blocks = (event["blocks"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        fun join(type: String) = blocks.filter { it.text("type") == type }.joinToString("") { it.text("text").orEmpty() }
        val keep = event.flag("canonical") == false && previous != null && previous.text.isNotEmpty()
        val seq = ++cursor
        rows[key] = AssistantChatItem(
            id = "a$seq",
            text = if (keep) previous!!.text else join("text"),
            reasoning = if (keep) previous!!.reasoning else join("reasoning"),
            seq = seq,
            time = event.long("time"),
            turn = event.turnNumber() ?: previous?.turn ?: openTurn?.turn,
            interrupted = event.flag("interrupted") == true,
            model = event.text("model"),
            rowKey = key,
            images = event.images().ifEmpty { previous?.images.orEmpty() },
        )
    }

    private fun toolCall(event: JsonObject) {
        markRunning()
        val callId = event.text("callId") ?: return
        val awaiting = permissionCalls.values.any { it.id == callId }
        // ACP can expose the host's MCP tool only as a presentation title.
        val name = event.text("name").orEmpty()
        if (name in hiddenTools) {
            rows.remove("tool:$callId")
            toolInputs.remove(callId)
            return
        }
        val presentation = event["presentation"] as? JsonObject
        val title = presentation?.text("title")
        val peer = listOfNotNull(name, title).firstOrNull { it.startsWith("mcp__peers__") }
            ?.removePrefix("mcp__peers__")?.takeIf { it.isNotBlank() }
        val tool = ToolChatItem(
            callId = callId,
            name = when (peer) { null -> name; "peers" -> peer; else -> "peers_$peer" },
            arguments = event.text("argsJson") ?: "{}",
            status = if (awaiting) ToolStatus.AWAITING_APPROVAL else ToolStatus.RUNNING,
            seq = ++cursor,
        )
        val shown = tool.presented(presentation)
        if (shown.name != tool.name || shown.arguments != tool.arguments) toolInputs[callId] = tool
        else toolInputs.remove(callId)
        rows["tool:$callId"] = shown
        if (awaiting) for ((id, target) in permissionCalls) {
            if (target.id == callId) permissions[id]?.let { permissions[id] = target.prompt.withToolContext(tool, it) }
        }
    }

    private fun toolResult(event: JsonObject) {
        val failed = event.flag("isError") == true
        val view = event["presentation"] as? JsonObject
        val raw = event.text("errorText")?.takeIf { failed && it.isNotBlank() } ?: event.text("text").orEmpty()
        updateTool(event.text("callId")) { tool ->
            val status = when {
                !failed -> ToolStatus.SUCCEEDED
                tool.status == ToolStatus.DENIED -> ToolStatus.DENIED
                else -> ToolStatus.FAILED
            }
            val images = event.images().ifEmpty { tool.resultParts.mapNotNull { (it as? ImagePart)?.attachment } }
            val text = when {
                view?.text("card") == "terminal" -> view.terminalResult(raw, failed)
                failed -> raw
                else -> view?.resultText(raw) ?: raw
            }
            val source = if (view?.text("card") == "diff") view else event["structured"] as? JsonObject
            val additions = buildMap<String, Any> {
                if (source != null && "diffs" in source) {
                    putAll(tool.diffEntriesMeta(source.toolDiffs(), tool.name, tool.arguments.toolArguments()))
                }
                if (!failed && (view?.text("card") == "read" || tool.name == "read")) {
                    numberedReadLines(text)?.let { put("lines", it) }
                }
            }
            tool.with(status = status, text = text, images = images, meta = tool.mergeMeta(additions))
        }
    }

    private fun updateTool(callId: String?, change: (ToolChatItem) -> ToolChatItem) {
        val key = "tool:${callId ?: return}"
        val tool = rows[key] as? ToolChatItem ?: return
        rows[key] = change(tool)
    }

    private fun permission(request: JsonObject, backendId: String?) {
        val id = request.text("requestId")?.takeIf { it.isNotEmpty() } ?: return
        val input = request["input"] as? JsonObject
        val name = request.text("toolName")?.takeIf(String::isNotBlank)
        val label = request.text("title") ?: request.text("displayName")
        val title = permissionToolName(name ?: label ?: "tool")
        val direct = request.permissionDetail(name)
        val nested = input?.permissionDetail(name)
        val detail = direct?.takeIf { it.command } ?: nested?.takeIf { it.command } ?: direct ?: nested
        val callId = request.text("callId")?.takeIf(String::isNotBlank)
        val dialog = input?.takeIf {
            backendId == "acp:pi" && callId?.startsWith("pi-ui-") == true && request.text("callKind") == "other" &&
                (it.text("method") == "select" || it.text("method") == "confirm")
        }
        val message = dialog?.text("message")?.takeIf(String::isNotBlank)
        val prompt = AgentPermissionRequest(
            requestId = id,
            title = dialog?.text("title")?.takeIf(String::isNotBlank) ?: title,
            detail = detail?.text ?: request.text("blockedPath") ?: message,
            piQuestion = dialog != null,
            command = detail?.command == true,
            description = if (dialog != null) message else input?.text("description") ?: label?.takeIf { name != null && it != name },
            reason = request.text("description") ?: request.text("reason"),
            displayReason = (request["displayReason"] as? JsonObject).orEmpty().mapNotNull { (language, value) ->
                (value as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.let { language to it.content }
            }.toMap(),
            choices = (request["options"] as? JsonArray).orEmpty().mapNotNull { element ->
                val option = element as? JsonObject ?: return@mapNotNull null
                val optionId = option.text("id") ?: return@mapNotNull null
                val optionLabel = option.text("label")?.trim()?.takeIf(String::isNotEmpty)
                    ?: option.text("name")?.trim()?.takeIf(String::isNotEmpty)
                AgentPermissionChoice(optionId, option.text("kind").orEmpty(), optionLabel)
            },
            defaultChoices = dialog == null && ("options" !in request || (request["options"] as? JsonArray)?.isEmpty() == true),
        )
        permissionCalls.remove(id)
        permissions[id] = prompt
        if (callId == null || dialog != null) return
        permissionCalls[id] = PermissionCall(callId, prompt)
        val tool = toolInputs[callId] ?: rows["tool:$callId"] as? ToolChatItem
        if (tool != null) permissions[id] = prompt.withToolContext(tool)
        updateTool(callId) { it.with(status = ToolStatus.AWAITING_APPROVAL) }
    }

    private fun question(request: JsonObject, at: Long?) {
        val id = request.text("requestId")?.takeIf { it.isNotEmpty() } ?: return
        val raw = (request["questions"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        if (raw.isEmpty()) return
        val first = raw.first()
        val intent = (first["intent"] as? JsonObject)?.takeIf { it.text("kind") == "plan-review" }
        val plan = intent?.let {
            val firstOption = (first["options"] as? JsonArray)?.firstOrNull() as? JsonObject
            val others = (intent["approveAlso"] as? JsonArray).orEmpty().mapNotNull { option ->
                (option as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
            }
            AgentPlanReview(intent.text("approve") ?: firstOption?.text("label"), others, intent.text("decline"))
        }
        if (plan != null) {
            val detail = first.text("detail").orEmpty()
            if (detail.isNotBlank()) plans[id] = AgentPlan(id, detail, plans[id]?.time ?: at, open = true)
        }
        questions[id] = AgentQuestionRequest(
            requestId = id,
            questions = raw.map { question ->
                AgentQuestionItem(
                    question = question.text("question").orEmpty(),
                    header = question.text("header"),
                    detail = question.text("detail"),
                    options = (question["options"] as? JsonArray).orEmpty().mapNotNull { element ->
                        val option = element as? JsonObject ?: return@mapNotNull null
                        AgentQuestionOption(option.text("label").orEmpty(), option.text("description"))
                    },
                    multiSelect = question.flag("multiSelect") == true,
                )
            },
            secret = first.flag("secret") == true,
            link = first.text("link"),
            allowsFreeText = first.flag("hideCustomInput") != true,
            dedicated = first.text("purpose") == "auth" || plan != null,
            planReview = plan,
        )
    }
}

private fun AssistantChatItem.with(
    text: String = this.text,
    reasoning: String = this.reasoning,
    streaming: Boolean = this.streaming,
    interrupted: Boolean = this.interrupted,
) = AssistantChatItem(
    id = id,
    text = text,
    reasoning = reasoning,
    seq = seq,
    time = time,
    turn = turn,
    streaming = streaming,
    interrupted = interrupted,
    model = model,
    rowKey = rowKey,
    images = images,
)

private fun String.toolArguments(): JsonObject? = if (trimEnd().endsWith('}')) {
    runCatching { Json.parseToJsonElement(this) as? JsonObject }.getOrNull()
} else null

/** Translate the Host's typed presentation, never guesses from a command or an arbitrary title. */
private fun ToolChatItem.presented(view: JsonObject?): ToolChatItem {
    val title = view?.text("title")?.takeIf(String::isNotBlank)
    val display = view?.text("displayKey")
    val diffs = if (view?.text("card") == "diff") view.toolDiffs() else emptyList()
    val canonical = when {
        name != "apply_patch" || diffs.isEmpty() -> chatToolName(name, display)
        diffs.singleOrNull()?.let { "oldText" in it && it["oldText"] == null } == true -> "write"
        else -> "edit"
    }
    // Keep incomplete or non-object ACP inputs intact. Never attempt to parse each partial fragment.
    val args = arguments.toolArguments() ?: return with(name = canonical)
    val fields = args.toMutableMap()
    fun first(vararg keys: String) = keys.firstNotNullOfOrNull { args.text(it)?.takeIf(String::isNotBlank) }
    fun set(key: String, value: String?) {
        if (value != null && value != args.text(key)) fields[key] = JsonPrimitive(value)
    }
    val shell = name == "shell" || name == "user_shell"
    if (shell && canonical != "bash" && title != null) fields.remove("command")
    when (canonical) {
        "bash", "pwsh" -> set("command", commandText(args["command"] ?: args["cmd"] ?: (args["argv"] as? JsonArray)))
        "read", "write", "edit" -> {
            val path = if (name == "NotebookEdit") first("notebook_path", "file_path") else first("file_path", "path", "Path")
            set("file_path", path ?: diffs.firstOrNull()?.get("path") ?: title)
            if (canonical == "write" && name == "apply_patch") set("content", diffs.single()["newText"])
        }
        "grep", "glob" -> set("pattern", first("pattern", "query") ?: title)
        "web_fetch" -> set("url", first("url") ?: title)
        "web_search" -> set("query", first("query") ?: title)
        "read_image" -> set("path", first("path") ?: title)
        "skill" -> set("name", first("skill", "name") ?: title)
        "subagent" -> {
            set("description", first("description", "nickname") ?: title)
            set("prompt", first("prompt", "message"))
        }
        "ask_user_question" -> (args["questions"] as? JsonArray)?.let { questions ->
            fields["questions"] = JsonArray(questions.mapIndexed { index, item ->
                if (item !is JsonObject || "id" in item) item else JsonObject(item + ("id" to JsonPrimitive("q" + index)))
            })
        }
        else -> if (args.isEmpty()) set("description", title)
    }
    val meta = when {
        canonical == "subagent" -> {
            val action = first("tool")?.takeIf { name == "collab_agent" && it != "spawnAgent" }
            if (action != null) mapOf("collab" to action) else mapOf("subagentId" to callId)
        }
        else -> {
            val additions = diffEntriesMeta(diffs, canonical, args)
            if (view?.text("card") == "terminal" ||
                (chatToolName(name) in setOf("bash", "pwsh") && (fields != args || title != null))
            ) {
                // Keep the display-only command out of arguments and permission requests.
                val display = if (view?.text("card") == "terminal" && (canonical == "bash" || canonical == "pwsh")) {
                    view.text("command")?.takeIf(String::isNotBlank)
                } else null
                additions + (AgentShellInput.KEY to AgentShellInput(arguments, title, display))
            } else additions.ifEmpty { null } ?: meta
        }
    }
    return with(name = canonical, arguments = if (fields == args) arguments else JsonObject(fields).toString(), meta = meta)
}

private fun JsonObject.terminalResult(raw: String, failed: Boolean): String {
    val output = if (failed && raw.isNotBlank()) raw else text("output")?.takeIf(String::isNotEmpty) ?: raw
    val exit = long("exitCode")?.takeUnless { it == 0L }
    val signal = text("signal")?.takeIf(String::isNotBlank)
    if (exit == null && signal == null) return output
    val tail = output.trimEnd()
    val lastLine = tail.substringAfterLast('\n')
    val signalled = signal != null && lastLine == "[$signal]"
    val statusLine = if (signalled) tail.substringBeforeLast('\n', "").substringAfterLast('\n').trimEnd() else lastLine
    // Pi can report the real status in its own text while ACP reports a generic 1.
    val reported = if (statusLine.startsWith("Command exited with code ")) statusLine.substringAfterLast(' ').toLongOrNull() else null
    val reportsExit = statusLine == "[exit $exit]" || reported == exit || (exit == 1L && reported != null && reported > 0)
    return buildString {
        append(output)
        fun status(line: String) {
            if (isNotEmpty() && last() != '\n') append('\n')
            append(line)
        }
        if (exit != null && !reportsExit) status("[exit $exit]")
        if (signal != null && !signalled) status("[$signal]")
    }
}

private fun JsonObject.resultText(raw: String): String = when (text("card")) {
    "read" -> (this["content"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.text("text") }
        ?.takeIf { it.isNotEmpty() }?.joinToString("") ?: raw
    "search" -> {
        val files = this["files"] as? JsonArray
        val lines = mutableListOf<String>()
        if (files != null) {
            for (entry in files) {
                val file = entry as? JsonObject ?: continue
                lines.add(file.text("path") ?: continue)
                for (element in (file["matches"] as? JsonArray).orEmpty()) {
                    val match = element as? JsonObject ?: continue
                    val number = match.long("lineNumber")?.toString().orEmpty()
                    val line = match.text("line") ?: continue
                    lines.add("  $number: $line")
                }
            }
        } else {
            for (path in (this["paths"] as? JsonArray).orEmpty()) {
                if (path is JsonPrimitive && path.isString) lines.add(path.content)
            }
        }
        if (lines.isNotEmpty() && flag("truncated") == true) long("total")?.let { lines.add("… $it") }
        lines.joinToString("\n").ifEmpty { raw }
    }
    else -> raw
}

private typealias AgentDiff = Map<String, String?>
// chatFileChanges reads 64 hunks plus one to indicate that the preview is incomplete.
private const val TOOL_DIFF_LIMIT = 65

private val patchHunkHeader = Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@""")

/** Claude/ACP send before and after text. Codex sends a unified patch for each updated file. */
private fun JsonObject.toolDiffs(): List<AgentDiff> = buildList {
    for (entry in (this@toolDiffs["diffs"] as? JsonArray).orEmpty()) {
        if (size >= TOOL_DIFF_LIMIT) break
        val diff = entry as? JsonObject ?: continue
        val path = diff.text("path")?.takeIf(String::isNotBlank)
        val patch = diff.text("patch")
        if (patch == null) {
            val after = diff.text("newText") ?: continue
            val values = mutableMapOf("path" to path, "newText" to after)
            if (diff["oldText"] === JsonNull || diff.text("oldText") != null) values["oldText"] = diff.text("oldText")
            add(values)
            continue
        }
        val before = mutableListOf<String>()
        val after = mutableListOf<String>()
        var hunkOldStart: String? = null
        var hunkNewStart: String? = null
        fun flush() {
            if (before.isEmpty() && after.isEmpty()) return
            add(buildMap {
                put("path", path)
                put("oldText", before.joinToString("\n"))
                put("newText", after.joinToString("\n"))
                hunkOldStart?.let { put("oldStart", it) }
                hunkNewStart?.let { put("newStart", it) }
            })
            before.clear()
            after.clear()
        }
        var inHunk = false
        for (line in patch.lineSequence()) when {
            line.startsWith("@@") -> {
                flush()
                if (size >= TOOL_DIFF_LIMIT) break
                val match = patchHunkHeader.find(line)
                hunkOldStart = match?.groupValues?.get(1)?.takeIf { it != "0" }
                hunkNewStart = match?.groupValues?.get(2)?.takeIf { it != "0" }
                inHunk = true
            }
            !inHunk && (line.startsWith("--- ") || line.startsWith("+++ ")) -> continue
            line.startsWith('+') -> after.add(line.drop(1))
            line.startsWith('-') -> before.add(line.drop(1))
            line.startsWith(' ') -> {
                val context = line.drop(1)
                before.add(context)
                after.add(context)
            }
        }
        flush()
    }
}

private val hiddenTools = setOf("TaskCreate", "TaskUpdate", "TaskList", "TaskGet", "update_steps")
private val readLinePattern = Regex("""^\s*(\d+)(?:→|\t)(.*)$""")

private fun numberedReadLines(text: String): List<Map<String, Any>>? {
    val body = when {
        text.endsWith("\r\n") -> text.dropLast(2)
        text.endsWith('\n') || text.endsWith('\r') -> text.dropLast(1)
        else -> text
    }
    if (body.isEmpty()) return null
    val lines = body.split("\r\n", "\n", "\r")
    val out = ArrayList<Map<String, Any>>(lines.size)
    for (line in lines) {
        val match = readLinePattern.matchEntire(line) ?: return null
        val number = match.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
        out.add(mapOf("number" to number, "text" to match.groupValues[2]))
    }
    return out.takeIf { it.isNotEmpty() }
}

private fun ToolChatItem.mergeMeta(additions: Map<String, Any>): Any? {
    if (additions.isEmpty()) return meta
    val existing = (meta as? Map<*, *>)?.entries
        ?.mapNotNull { (k, v) -> if (k is String && v != null) k to v else null }
        ?.toMap().orEmpty()
    return existing + additions
}

private fun ToolChatItem.diffEntriesMeta(diffs: List<AgentDiff>, tool: String, args: JsonObject?): Map<String, Any> {
    if (diffs.isEmpty()) return emptyMap()
    // For a targeted edit the original snippet is more useful than the Host's whole-file diff.
    if (tool == "edit" && args?.text("old_string") != null && args.text("new_string") != null) return emptyMap()
    return buildMap {
        put("diffs", diffs)
        if (tool == "write" && diffs.all { "oldText" in it && it["oldText"] == null }) put("operation", "create")
        if (tool != "apply_patch" && diffs.all { "oldStart" !in it && "newStart" !in it && it["oldText"] != null }) {
            put("fullFile", true)
        }
    }
}

private fun ToolChatItem.with(
    status: ToolStatus = this.status,
    text: String? = null,
    images: List<ImageAttachment> = emptyList(),
    name: String = this.name,
    arguments: String = this.arguments,
    meta: Any? = this.meta,
) = ToolChatItem(
    callId = callId,
    name = name,
    arguments = arguments,
    status = status,
    seq = seq,
    meta = meta,
    resultParts = if (text == null) resultParts else buildList {
        if (text.isNotEmpty()) add(TextPart(text))
        images.forEach { add(ImagePart(it)) }
    },
)

// Only opaque ids registered by the live Agent Host are resolved, never URLs or paths.
private val imageId = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,255}")

private fun JsonObject.images(): List<ImageAttachment> {
    val refs = this["images"] as? JsonArray ?: return emptyList()
    // The Host keeps the most recent 200 references per live session.
    return refs.takeLast(200).mapNotNull { element ->
        val ref = element as? JsonObject ?: return@mapNotNull null
        val id = ref.text("id")?.takeIf(imageId::matches) ?: return@mapNotNull null
        ImageAttachment(
            attachmentId = id,
            mediaType = ref.text("mediaType") ?: "application/octet-stream",
            width = ref.long("width")?.takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt(),
            height = ref.long("height")?.takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt(),
            name = ref.text("name")?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()?.takeIf { it.isNotEmpty() },
        )
    }
}

internal fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.flag(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

internal fun JsonObject.long(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()

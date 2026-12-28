package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.chat.AgentTurnBoundary
import io.github.kouzakiumi.dsh_pocket.chat.chatPatchPaths
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentHostPrompt
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentStallPrompt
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
)

private fun permissionToolName(name: String) = when (name) {
    "Bash", "PowerShell", "execute", "shell", "user_shell" -> "bash"
    "Write" -> "write"
    "Read" -> "read"
    "Edit", "MultiEdit", "NotebookEdit" -> "edit"
    "WebSearch" -> "web_search"
    "WebFetch", "fetch" -> "web_fetch"
    else -> name
}

/** Never use the truncated one-line tool summary as the command a person is authorizing. */
private fun JsonObject.permissionDetail(name: String): String? {
    if (name == "apply_patch") {
        text("input")?.let { patch ->
            val paths = chatPatchPaths(patch)
            if (paths.isNotEmpty()) return paths.joinToString("\n")
        }
    }
    val command = this["command"] as? JsonArray
    if (command != null && command.isNotEmpty() && command.all { it is JsonPrimitive && it.isString }) {
        return command.joinToString(" ") { (it as JsonPrimitive).content }
    }
    return listOf("command", "cmd", "file_path", "notebook_path", "path", "url", "query", "pattern")
        .firstNotNullOfOrNull { text(it)?.takeIf(String::isNotBlank) }
}

private fun AgentPermissionRequest.withToolContext(
    tool: ToolChatItem,
    previous: AgentPermissionRequest = this,
): AgentPermissionRequest {
    val args = if (tool.arguments.trimEnd().endsWith('}')) {
        runCatching { Json.parseToJsonElement(tool.arguments) as? JsonObject }.getOrNull()
    } else null
    val next = copy(
        title = permissionToolName(tool.name.ifBlank { title }),
        detail = args?.permissionDetail(tool.name) ?: detail,
        description = args?.text("description")?.takeIf(String::isNotBlank) ?: description,
        ticket = previous.ticket,
    )
    // A late tool.call can reveal the command while the confirmation is showing. Require
    // a fresh tap if what is being approved changed, but keep the ticket on identical replays.
    return if (next == previous) previous else next.copy(ticket = AgentWorkId())
}

/** Only unambiguous backend choices are actionable. Refusal remains possible on malformed requests. */
internal fun permissionChoices(request: AgentPermissionRequest): List<Pair<AgentPermissionDecision, String?>> {
    if (request.choices.isEmpty() && request.defaultChoices) {
        return listOf(AgentPermissionDecision.ALLOW_ONCE to null, AgentPermissionDecision.REJECT to null)
    }
    val ids = request.choices.groupingBy { it.id }.eachCount()
    val offered = request.choices.mapNotNull { choice ->
        if (choice.id.isBlank() || ids[choice.id] != 1) return@mapNotNull null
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
) {
    val composerQuestion: AgentQuestionRequest?
        get() = questions.singleOrNull()?.takeIf {
            permissions.isEmpty() && it.questions.size == 1 && it.allowsFreeText &&
                !it.dedicated && !it.secret && it.link == null
        }
}

private const val TOOL_OUTPUT_TAIL = 4096
private const val STALL = "codex-model-stalled"
private const val STALL_ROW = "notice:$STALL"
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
    private val questions = LinkedHashMap<String, AgentQuestionRequest>()
    private var title: String? = null
    private var status = "idle"
    private var cursor = 0

    fun reset() {
        newerCodexRelease = false
        if (!lane) activity = AgentActivityLog()
        rows.clear()
        turns.clear()
        turnView = null
        permissions.clear()
        permissionCalls.clear()
        questions.clear()
        title = null
        status = "idle"
        cursor = 0
    }

    fun apply(events: List<JsonObject>) {
        var index = 0
        while (index < events.size) {
            val event = events[index]
            val log = activity
            if (log != null && event.text("type") == "task.output" && event.text("parentCallId") == null) {
                index = log.output(events, index)
            } else {
                applyOne(event)
                index++
            }
        }
    }

    internal fun cost(report: AgentSessionCost?) {
        activity?.cost(report)
    }

    fun snapshot() = AgentTimelineSnapshot(
        items = rows.values.toList(),
        turns = turnView ?: turns.toList().also { turnView = it },
        permissions = permissions.values.toList(),
        questions = questions.values.toList(),
        title = title,
        running = status == "running" || status == "requires-action",
        tasks = activity?.tasks.orEmpty(),
        lanes = activity?.lanes.orEmpty(),
        usage = activity?.usage ?: AgentUsage(),
        queue = activity?.queue.orEmpty(),
        goal = activity?.goal,
        todos = activity?.todos.orEmpty(),
    )

    internal fun applyOne(event: JsonObject) {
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
        if ((rows[STALL_ROW] as? NoticeChatItem)?.kind == STALL) {
            when (type) {
                "turn.start", "turn.end", "assistant.delta", "assistant.message", "tool.call" -> rows.remove(STALL_ROW)
                "session.status" -> if (event.text("status") in listOf("idle", "disposed")) rows.remove(STALL_ROW)
            }
        }
        when (type) {
            "session.ready" -> {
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
            "turn.end" -> {
                val turn = openTurn
                turnEnd(event)
                if (turn != null) {
                    // The Agent protocol defaults a bare turn.end to completed. An idle
                    // status or a page beginning halfway through a turn is insufficient.
                    val reason = event["reason"]
                    turns[turns.lastIndex] = turn.copy(
                        endSeq = ++cursor, end = event.long("time") ?: System.currentTimeMillis(),
                        reason = when {
                            reason == null || (reason is JsonObject && "kind" !in reason) -> "completed"
                            else -> (reason as? JsonObject)?.text("kind")
                        },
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
                    val text = (tool.resultText + event.text("text").orEmpty()).takeLast(TOOL_OUTPUT_TAIL)
                    tool.with(text = text)
                }
            }
            "tool.result" -> toolResult(event)
            "permission.request" -> permission(event["request"] as? JsonObject ?: return)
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
            "question.request" -> question(event["request"] as? JsonObject ?: return)
            "question.settled" -> questions.remove(event.text("requestId"))
            "notice" -> {
                val level = event.text("level")
                if (level == "error" || level == "warning" || level == "info") {
                    val key = event.text("key")
                    val text = event.text("text").orEmpty()
                    when {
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

    private fun turnEnd(event: JsonObject) {
        if (status == "running" || status == "requires-action") status = "idle"
        for ((key, row) in rows.entries.toList()) {
            if (row is AssistantChatItem && row.streaming) {
                rows[key] = row.with(streaming = false, interrupted = true)
            }
        }
        val reason = event["reason"] as? JsonObject
        when (reason?.text("kind")) {
            "error" -> notice("error", agentHostPrompt(reason.text("message").orEmpty(), strings))
            "interrupted" -> notice("interrupted", "")
            "aborted" -> notice("aborted", "")
            "blocked" -> notice("blocked", agentHostPrompt(reason.text("detail").orEmpty(), strings))
            "other" -> notice("error", agentHostPrompt(reason.text("label").orEmpty(), strings))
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
        val title = (event["presentation"] as? JsonObject)?.text("title")
        val peer = listOfNotNull(name, title).firstOrNull { it.startsWith("mcp__peers__") }
            ?.removePrefix("mcp__peers__")?.takeIf { it.isNotBlank() }
        val tool = ToolChatItem(
            callId = callId,
            name = when (peer) { null -> name; "peers" -> peer; else -> "peers_$peer" },
            arguments = event.text("argsJson") ?: "{}",
            status = if (awaiting) ToolStatus.AWAITING_APPROVAL else ToolStatus.RUNNING,
            seq = ++cursor,
        )
        rows["tool:$callId"] = tool
        if (awaiting) for ((id, target) in permissionCalls) {
            if (target.id == callId) permissions[id]?.let { permissions[id] = target.prompt.withToolContext(tool, it) }
        }
    }

    private fun toolResult(event: JsonObject) {
        val failed = event.flag("isError") == true
        val text = (if (failed) event.text("errorText") else null) ?: event.text("text").orEmpty()
        updateTool(event.text("callId")) { tool ->
            val status = when {
                !failed -> ToolStatus.SUCCEEDED
                tool.status == ToolStatus.DENIED -> ToolStatus.DENIED
                else -> ToolStatus.FAILED
            }
            val images = event.images().ifEmpty { tool.resultParts.mapNotNull { (it as? ImagePart)?.attachment } }
            tool.with(status = status, text = text, images = images)
        }
    }

    private fun updateTool(callId: String?, change: (ToolChatItem) -> ToolChatItem) {
        val key = "tool:${callId ?: return}"
        val tool = rows[key] as? ToolChatItem ?: return
        rows[key] = change(tool)
    }

    private fun permission(request: JsonObject) {
        val id = request.text("requestId")?.takeIf { it.isNotEmpty() } ?: return
        val input = request["input"] as? JsonObject
        val name = request.text("toolName")?.takeIf(String::isNotBlank)
        val label = request.text("title") ?: request.text("displayName")
        val title = permissionToolName(name ?: label ?: "tool")
        val prompt = AgentPermissionRequest(
            requestId = id,
            title = title,
            detail = request.permissionDetail(title) ?: input?.permissionDetail(title) ?: request.text("blockedPath"),
            description = input?.text("description") ?: label?.takeIf { name != null && it != name },
            reason = request.text("description") ?: request.text("reason"),
            displayReason = (request["displayReason"] as? JsonObject).orEmpty().mapNotNull { (language, value) ->
                (value as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.let { language to it.content }
            }.toMap(),
            choices = (request["options"] as? JsonArray).orEmpty().mapNotNull { element ->
                val option = element as? JsonObject ?: return@mapNotNull null
                val optionId = option.text("id") ?: return@mapNotNull null
                AgentPermissionChoice(optionId, option.text("kind").orEmpty(), option.text("label"))
            },
            defaultChoices = "options" !in request || (request["options"] as? JsonArray)?.isEmpty() == true,
        )
        permissionCalls.remove(id)
        permissions[id] = prompt
        val callId = request.text("callId")?.takeIf(String::isNotBlank) ?: return
        permissionCalls[id] = PermissionCall(callId, prompt)
        val tool = rows["tool:$callId"] as? ToolChatItem
        if (tool != null) permissions[id] = prompt.withToolContext(tool)
        updateTool(callId) { it.with(status = ToolStatus.AWAITING_APPROVAL) }
    }

    private fun question(request: JsonObject) {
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

private fun ToolChatItem.with(
    status: ToolStatus = this.status,
    text: String? = null,
    images: List<ImageAttachment> = emptyList(),
) = ToolChatItem(
    callId = callId,
    name = name,
    arguments = arguments,
    status = status,
    seq = seq,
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

package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.ui.unit.IntSize
import io.github.kouzakiumi.dsh_pocket.core.protocol.validWorkspaceFilePath
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.roundToInt

/** Flutter chat_list_follow.dart uses a 70 ms time constant for a new line.
 * Use frame time and whole pixels so a slow last pixel cannot stall scrolling. */
internal fun chatFollowStep(gap: Int, elapsedNanos: Long): Int {
    if (gap <= 0) return 0
    return (gap * (1 - exp(-elapsedNanos / 70_000_000.0))).roundToInt().coerceIn(1, gap)
}

internal data class TimelinePosition(val first: Int, val offset: Int, val count: Int, val viewport: IntSize) {
    fun movedUpFrom(previous: TimelinePosition?): Boolean =
        previous != null && count == previous.count && viewport == previous.viewport &&
            (first < previous.first || first == previous.first && offset < previous.offset)
}

/** The reply toolbar belongs to the last completed answer in a turn or before an interjection. */
internal fun List<ChatItem>.endsReply(index: Int): Boolean {
    val reply = get(index) as? AssistantChatItem ?: return false
    if (reply.streaming || reply.screenLine || reply.text.isBlank()) return false
    for (i in index + 1 until size) {
        when (val next = get(i)) {
            is UserChatItem -> return true
            is AssistantChatItem -> {
                if (next.turn != null && reply.turn != null && next.turn != reply.turn) return true
                if (!next.screenLine && (next.streaming || next.text.isNotBlank())) return false
            }
            is ToolChatItem -> when (next.status) {
                ToolStatus.STREAMING, ToolStatus.RUNNING, ToolStatus.AWAITING_APPROVAL -> return false
                else -> Unit
            }
            else -> Unit
        }
    }
    return true
}

/** [scrollOffset] is `LazyListState.firstVisibleItemScrollOffset`, not item.offset. */
data class ChatTimelineAnchor(val key: String, val scrollOffset: Int)

/** Pure scroll decision, kept independent from Compose so it is JVM-testable. */
data class ChatTimelineScrollDecision(
    val scrollToBottom: Boolean = false,
    val anchor: ChatTimelineAnchor? = null,
)

/**
 * Stable, unique LazyColumn keys. Duplicate protocol keys are rare but possible
 * while a live draft is replaced; the occurrence suffix keeps Compose from
 * rejecting the whole list while remaining stable for unchanged duplicates.
 */
fun chatTimelineKeys(items: List<ChatItem>, previous: List<String> = emptyList()): List<String> {
    // Streaming usually changes just the text. Reuse the existing unique keys and avoid rebuilding
    // a history-sized set on every chunk. A duplicate or changed row takes the normal path.
    if (items.size == previous.size && items.indices.all { items[it].key == previous[it] }) return previous
    val used = HashSet<String>()
    val lastSuffix = HashMap<String, Int>()
    return items.map { item ->
        val base = item.key
        var candidate = base
        var occurrence = lastSuffix[base] ?: 1
        while (!used.add(candidate)) {
            occurrence += 1
            candidate = "$base#$occurrence"
        }
        if (occurrence > 1) lastSuffix[base] = occurrence
        candidate
    }
}

/**
 * Pinned readers follow new content. Readers away from the bottom keep the
 * exact first-visible key and offset when history is prepended or rows change.
 */
fun chatTimelineScrollDecision(
    previousKeys: List<String>,
    nextKeys: List<String>,
    anchor: ChatTimelineAnchor?,
    pinned: Boolean,
): ChatTimelineScrollDecision {
    if (nextKeys.isEmpty()) return ChatTimelineScrollDecision()
    if (previousKeys.isEmpty() || pinned) return ChatTimelineScrollDecision(scrollToBottom = true)
    if (nextKeys == previousKeys) return ChatTimelineScrollDecision()
    if (nextKeys.size >= previousKeys.size && nextKeys.subList(0, previousKeys.size) == previousKeys) {
        return ChatTimelineScrollDecision()
    }
    val safeAnchor = anchor ?: return ChatTimelineScrollDecision()
    val index = nextKeys.indexOf(safeAnchor.key)
    return if (index >= 0) {
        ChatTimelineScrollDecision(anchor = safeAnchor)
    } else {
        ChatTimelineScrollDecision()
    }
}

data class ChatToolSummary(val title: String, val detail: String?)

class ChatChildOpener(val ids: Set<String>, val open: (String) -> Boolean)

val LocalChatChildren = androidx.compose.runtime.compositionLocalOf<ChatChildOpener?> { null }

private val startedChild = Regex("""^started subagent ([\w:./-]+)(?:$|\s)""")

internal fun ToolChatItem.childId(): String? = when (name) {
    "subagent", "subagent_fork" -> (meta.field("subagentId") as? String)?.takeIf { it.isNotBlank() }
        ?: (meta.field("name") as? String)?.takeIf { meta.field("kind") == "activation" && it.isNotBlank() }
        ?: startedChild.find(resultText.trim())?.groupValues?.get(1)
    "send_message", "interrupt_agent" -> arguments.toJsonObjectOrNull()?.let {
        it.nonBlankString("agent") ?: it.nonBlankString("agent_id")
    }
    else -> null
}

/** Best-effort one-line tool summary without interpreting tool output. */
fun chatToolSummary(tool: ToolChatItem): ChatToolSummary {
    val args = tool.arguments.toJsonObjectOrNull()
    val path = args?.nonBlankString("file_path") ?: args?.nonBlankString("path")
    val file = path?.replace('\\', '/')?.trimEnd('/')?.let { full ->
        val name = full.substringAfterLast('/')
        val parent = full.substringBeforeLast('/', "")
        if (parent.isEmpty()) name else "$name · $parent"
    }
    val detail = file?.takeIf { chatToolName(tool.name) in FILE_TOOLS || chatToolName(tool.name) in setOf("read", "read_image") }
        ?: args?.nonBlankString("command")
        ?: args?.nonBlankString("pattern")
        ?: args?.nonBlankString("description")
        ?: args?.nonBlankString("query")
        ?: args?.nonBlankString("url")
        ?: args?.nonBlankString("title")
        ?: args?.nonBlankString("name")
        ?: file
    return ChatToolSummary(tool.name, detail?.take(SUMMARY_LIMIT)?.lineSequence()?.firstOrNull())
}

/** Rows start with the unified diff marker. A preview never becomes a patch. */
data class ChatFileHunk(
    val rows: List<String>,
    val limited: Boolean = false,
    val preview: String? = null,
    val edit: Int = 1,
    val oldStart: Int? = null,
    val newStart: Int? = null,
) {
    override fun toString() = "ChatFileHunk(${rows.size} rows, limited=$limited)"
}

data class ChatFileChange(
    val path: String,
    val added: Int?,
    val removed: Int?,
    val created: Boolean,
    val deleted: Boolean,
    val hunks: List<ChatFileHunk> = emptyList(),
)

private fun workspaceRoot(cwd: String?) =
    cwd?.trimEnd('/')?.takeIf { it.startsWith('/') && validWorkspaceFilePath(it.drop(1)) }

private fun relativeWorkspaceFile(path: String, root: String?): String? {
    if (path.length > 4096) return null
    val name = if (path.startsWith('/')) {
        if (root == null || !path.startsWith("$root/")) return null
        path.substring(root.length + 1)
    } else path.removePrefix("./")
    return name.takeIf { validWorkspaceFilePath(it) && ':' !in it.substringBefore('/') && !it.startsWith("~/") }
}

private const val MEDIA_KEY = "dsh-go/media"

private fun Any?.field(key: String): Any? = when (this) {
    is JSONObject -> opt(key)
    is Map<*, *> -> get(key)
    else -> null
}

/** Never let a caller substitute a different file for a path-only read_image result. */
fun ToolChatItem.readImagePath(): String? {
    if (name != "read_image" || status != ToolStatus.SUCCEEDED || seq == null ||
        resultParts.any { it is io.github.kouzakiumi.dsh_pocket.nativeclient.ImagePart } ||
        meta.field(MEDIA_KEY) != null) return null
    return (meta.field("path") as? String ?: arguments.takeIf { it.length <= 8192 }
        ?.toJsonObjectOrNull()?.opt("path") as? String)?.takeIf { it.isNotBlank() && it.length <= 4096 }
}

data class ChatMediaRequest(
    val model: String? = null, val label: String? = null, val provider: String? = null,
    val ratio: String? = null, val amount: Int? = null, val detail: String? = null,
)

data class ChatMediaFile(val width: Int? = null, val height: Int? = null, val duration: Double? = null)
data class ChatMediaCost(val estimate: Double, val currency: String)
data class ChatMediaProvenance(
    val c2pa: Boolean = false, val implicitLabel: Boolean = false, val visibleMark: Boolean = false,
)

data class ChatMediaResult(
    val video: Boolean,
    val status: ToolStatus,
    val files: List<String>,
    val error: String? = null,
    val prompt: String? = null,
    val revised: String? = null,
    val request: ChatMediaRequest = ChatMediaRequest(),
    /** Only the accepted, normalized result paths have details. These values never name another file. */
    val fileInfo: Map<String, ChatMediaFile> = emptyMap(),
    val cost: ChatMediaCost? = null,
    val provenance: ChatMediaProvenance = ChatMediaProvenance(),
) {
    val firstImage: String? get() = files.firstOrNull { it.mediaKind() == "image" }
    val firstVideo: String? get() = files.firstOrNull { it.mediaKind() == "video" }
}

val LocalMediaCard = androidx.compose.runtime.compositionLocalOf<
    (@androidx.compose.runtime.Composable (ChatMediaResult) -> Unit)?
> { null }

/** A successful tool call may only have queued a job. Never follow a URL, poster or prompt. */
internal fun chatMediaResult(tool: ToolChatItem, cwd: String?): ChatMediaResult? {
    val media = tool.meta.field(MEDIA_KEY) ?: return null
    val version = media.field("v")
    if (version != null && (version as? Number)?.toDouble() != 1.0) return null
    val kind = media.field("kind")
    fun string(value: Any?, max: Int = 160) = (value as? String)?.takeIf { it.isNotBlank() && it.length <= max }
    fun dimension(value: Any?) = (value as? Number)?.toDouble()
        ?.takeIf { it in 1.0..Int.MAX_VALUE.toDouble() && it % 1.0 == 0.0 }?.toInt()
    fun result(video: Boolean, status: ToolStatus, code: String? = null,
               info: Map<String, ChatMediaFile> = emptyMap()): ChatMediaResult {
        val request = media.field("request")
        val amount = (request.field(if (video) "seconds" else "n") as? Number)?.toDouble()
            ?.takeIf { it in 1.0..10000.0 && (video || it % 1.0 == 0.0) }?.let { kotlin.math.floor(it + 0.5).toInt() }
        val cost = media.field("cost")
        val estimate = (cost.field("estimate") as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0 }
        val currency = when (val value = cost.field("currency")) {
            null, JSONObject.NULL -> "CNY"
            else -> string(value, 16)?.takeIf { it.all { ch -> ch in 'A'..'Z' || ch in 'a'..'z' } }
        }
        val origin = media.field("provenance")
        return ChatMediaResult(video, status, info.keys.toList(), code,
            string(media.field("prompt"), 32768), string(media.field("revisedPrompt"), 32768),
            ChatMediaRequest(string(request.field("model")), string(request.field("label")),
                string(request.field("provider")), string(request.field("aspect")), amount,
                string(if (video) request.field("resolution") ?: request.field("res") else request.field("quality"))),
            fileInfo = info,
            cost = if (estimate != null && currency != null) ChatMediaCost(estimate, currency) else null,
            provenance = ChatMediaProvenance(origin.field("c2pa") == true, origin.field("implicitLabel") == true,
                origin.field("visibleMark") == true))
    }
    val status = when (media.field("status")) {
        "running" -> ToolStatus.RUNNING
        "failed" -> ToolStatus.FAILED
        "done", null -> ToolStatus.SUCCEEDED
        else -> return null
    }
    if (tool.status != ToolStatus.SUCCEEDED && !(tool.status == ToolStatus.FAILED && status == ToolStatus.FAILED)) return null
    if (status != ToolStatus.SUCCEEDED) {
        if (kind != "image" && kind != "video") return null
        val error = media.field("error")
        val code = error.field("code") as? String
        return result(kind == "video", status,
            if (code == "policy" && error.field("text") == "output") "policy-output" else code)
    }
    val items = when (val raw = media.field("items")) {
        is JSONArray -> List(minOf(raw.length(), MAX_MEDIA_ROWS)) { raw.opt(it) }
        is List<*> -> raw.take(MAX_MEDIA_ROWS)
        else -> return null
    }
    val root = workspaceRoot(cwd)
    val info = buildMap<String, ChatMediaFile> {
        for (item in items) {
            val path = relativeWorkspaceFile(item.field("path") as? String ?: continue, root) ?: continue
            if (path.mediaKind() == null || containsKey(path)) continue
            val duration = (item.field("duration") as? Number)?.toDouble()?.takeIf { it in 0.0..Int.MAX_VALUE.toDouble() }
            put(path, ChatMediaFile(dimension(item.field("width")), dimension(item.field("height")), duration))
        }
    }
    val first = info.keys.firstOrNull() ?: return null
    return result(first.mediaKind() == "video", status, info = info)
}

private fun String.mediaKind() = when (substringAfterLast('.', "").lowercase()) {
    "jpg", "jpeg", "gif", "png", "webp", "bmp", "heif", "heic", "avif" -> "image"
    "mp4", "m4v", "mov", "3gp", "mkv", "webm" -> "video"
    else -> null
}

/** Extract only declared files and successful structured tool results on demand. */
fun chatWorkspaceFiles(frame: NativeChatFrame): List<String> {
    if (frame.phase != NativeChatFrame.Phase.READY && frame.phase != NativeChatFrame.Phase.PAUSED) return emptyList()
    return chatWorkspaceFiles(frame.items, frame.cwd, frame.presentedFiles)
}

internal fun chatWorkspaceFiles(items: List<ChatItem>, cwd: String?, presented: List<String>): List<String> {
    val root = workspaceRoot(cwd)
    fun relative(path: String) = relativeWorkspaceFile(path, root)
    val latest = linkedMapOf<String, Boolean>()
    val tools = items.asReversed().asSequence().filterIsInstance<ToolChatItem>()
        .filter { it.status == ToolStatus.SUCCEEDED &&
            (it.name == "present" || it.name in FILE_TOOLS || it.meta.field(MEDIA_KEY) != null) }
    for (tool in tools.take(64)) {
        if (latest.size >= 64) break
        chatMediaResult(tool, cwd)?.files?.forEach { latest.putIfAbsent(it, true) }
        if (tool.name == "present") {
            val files = tool.arguments.toJsonObjectOrNull()?.optJSONArray("files") ?: continue
            for (index in 0 until minOf(files.length(), 64)) {
                val path = files.optJSONObject(index)?.string("path") ?: continue
                relative(path)?.let { latest.putIfAbsent(it, true) }
            }
        } else for (change in chatFileChanges(tool, includeDiff = false)) {
            relative(change.path)?.let { latest.putIfAbsent(it, !change.deleted) }
        }
    }
    return (presented.mapNotNull(::relative) + latest.keys).asSequence()
        .filter { latest[it] != false }.distinct().take(64).toList()
}

/** One shared budget per tool result, including repeated edits of the same file. */
fun chatFileChanges(tool: ToolChatItem): List<ChatFileChange> = chatFileChanges(tool, includeDiff = true)

internal fun chatFileChanges(tool: ToolChatItem, includeDiff: Boolean): List<ChatFileChange> {
    if (tool.status != ToolStatus.SUCCEEDED) return emptyList()
    val diffs = tool.meta.diffEntries()
    if (tool.name !in FILE_TOOLS && diffs.isEmpty()) return emptyList()
    val args = tool.arguments.toJsonObjectOrNull()
    val recorded = if (includeDiff) null else when (val meta = tool.meta) {
        is JSONObject -> meta.nonBlankString("path")
        is Map<*, *> -> meta["path"] as? String
        else -> null
    }
    val argumentPath = recorded ?: args?.nonBlankString("file_path") ?: args?.nonBlankString("path")
    val patchFiles = if (tool.name == "apply_patch") {
        args?.string("input")?.let(::parsePatchFiles).orEmpty()
    } else emptyList()
    val patchOperations = patchFiles.associateBy { it.path.patchName() }
    val command = args?.nonBlankString("command")
    val operation = tool.meta.operation() ?: command
    val grouped = linkedMapOf<String, ChatFileChange>()
    var remainingText = MAX_DIFF_CHARS
    var remainingLines = MAX_DIFF_LINES * 2

    fun add(path: String, before: String?, after: String?) {
        if (path.length > 4096) return
        val key = path.patchName()
        if (key !in grouped && grouped.size >= MAX_DIFF_HUNKS) return
        val action = patchOperations[key]?.operation ?: operation
        val created = action == "create" || action == "Add File"
        val deleted = action == "delete" || action == "Delete File"
        if (!includeDiff) {
            grouped[key] = ChatFileChange(path, null, null, created, deleted)
            return
        }
        val old = before ?: if (created || action == "insert") "" else null
        val new = after ?: if (deleted) "" else null
        val known = old != null && new != null
        val rows = if (old != null && new != null && old.length <= remainingText && new.length <= remainingText - old.length) {
            remainingText -= old.length + new.length
            diffRows(old, new, remainingLines)
        } else null
        if (rows != null) remainingLines -= rows.size + rows.count { it.startsWith(' ') }
        val start = when {
            created -> 1
            action == "insert" -> (args?.opt("insert_line") as? Int)?.takeIf { it in 0..Int.MAX_VALUE - 1024 }?.plus(1)
            else -> null
        }
        val hunk = if (rows != null) ChatFileHunk(rows, limited = diffs.size > MAX_DIFF_HUNKS, newStart = start) else {
            // Keep at most one Unicode-safe chunk from each supplied side.
            val preview = buildString {
                if (!old.isNullOrEmpty()) append("---\n").append(MessageChunks(old)[0])
                if (!new.isNullOrEmpty()) append(if (isEmpty()) "+++\n" else "\n+++\n").append(MessageChunks(new)[0])
            }
            ChatFileHunk(emptyList(), limited = known || (old?.length ?: 0) > MAX_DIFF_LINE_CHARS || (new?.length ?: 0) > MAX_DIFF_LINE_CHARS,
                preview = preview.takeIf { it.isNotEmpty() })
        }
        val previous = grouped[key]
        val complete = rows?.takeIf { diffs.size <= MAX_DIFF_HUNKS && (previous == null || previous.added != null) }
        grouped[key] = ChatFileChange(
            path = previous?.path ?: path,
            added = complete?.let { lines -> (previous?.added ?: 0) + lines.count { it.startsWith('+') } },
            removed = complete?.let { lines -> (previous?.removed ?: 0) + lines.count { it.startsWith('-') } },
            created = previous?.created == true || created,
            deleted = previous?.deleted != false && deleted,
            hunks = previous?.hunks.orEmpty() + hunk,
        )
    }

    for (diff in diffs.take(MAX_DIFF_HUNKS)) {
        val path = diff.nonBlankString("path") ?: patchFiles.singleOrNull()?.path ?: argumentPath ?: continue
        // DSH explicitly sends oldText = null for a pure insertion. An omitted field carries no such proof.
        val old = if (diff.has("oldText") && diff.isNull("oldText")) "" else diff.string("oldText")
        add(path, old, diff.string("newText"))
    }
    if (tool.name == "apply_patch") {
        for ((key, file) in patchOperations) if (key !in grouped) add(file.path, null, null)
    } else if (grouped.isEmpty() && recorded != null && command != "view") {
        add(recorded, null, null)
    } else if (grouped.isEmpty() && args != null && argumentPath != null && command != "view") {
        add(argumentPath, args.string("old_string") ?: args.string("old_str") ?: args.string("oldText"),
            args.string("new_string") ?: args.string("new_str") ?: args.string("newText")
                ?: args.string("content") ?: args.string("file_text"))
    }
    return grouped.values.toList()
}

/** A presentation of the loaded payload only. A read path is never opened or resolved here. */
internal class ToolCodePreview(
    val block: MarkdownBlock.CodeBlock,
    val path: String? = null,
    val firstLine: Int? = null,
    val replacesResult: Boolean = false,
)

private fun String.looksLikeUnifiedDiff(): Boolean {
    var file = false
    var change = false
    for (line in lineSequence()) {
        if (line.startsWith("@@ -") && line.getOrNull(4)?.isDigit() == true) return true
        if (line.startsWith("--- ") || line.startsWith("+++ ")) file = true
        if ((line.startsWith('+') && !line.startsWith("+++")) ||
            (line.startsWith('-') && !line.startsWith("---"))) change = true
        if (file && change) return true
    }
    return false
}

internal fun ToolChatItem.codePreview(text: String, changes: List<ChatFileChange>): ToolCodePreview? {
    if (status != ToolStatus.SUCCEEDED) return null
    if (!needsMessageReader(text) && text.looksLikeUnifiedDiff()) {
        return ToolCodePreview(MarkdownBlock.CodeBlock("diff", text), replacesResult = true)
    }
    if (name != "read" && name !in FILE_TOOLS) return null
    val args = arguments.toJsonObjectOrNull()
    fun metadata(key: String) = when (val source = meta) {
        is JSONObject -> source.nonBlankString(key)
        is Map<*, *> -> (source[key] as? String)?.takeIf { it.isNotBlank() }
        else -> null
    }
    val path = (args?.nonBlankString("file_path") ?: args?.nonBlankString("path") ?: metadata("path"))
        ?.takeIf { it.length <= 4096 && it.none(Char::isISOControl) }
    val hint = metadata("lang")?.takeIf { it.length <= 64 }
    val language = path?.let(::languageForCodePath) ?: normalizeCodeLanguage(hint)
    val content = when {
        name == "write" -> args?.string("content")
        name == "str_replace_editor" && args?.string("command") == "create" -> args.string("file_text")
        else -> null
    }
    // Use only computed, complete hunks. A patch request alone is not proof of an applied edit.
    // Unlike an exported patch these rows do not invent a starting line for unplaced snippets.
    if (changes.isNotEmpty() && (content == null || meta.diffEntries().isNotEmpty()) &&
        changes.all { file -> file.hunks.isNotEmpty() && file.hunks.all { !it.limited && it.rows.isNotEmpty() } }) {
        val diff = buildString {
            for (file in changes) {
                appendLine(if (file.created) "--- /dev/null" else "--- " + file.path)
                appendLine(if (file.deleted) "+++ /dev/null" else "+++ " + file.path)
                file.hunks.forEachIndexed { index, hunk ->
                    if (index > 0) appendLine("@@")
                    hunk.rows.forEach { appendLine(it) }
                }
            }
        }
        return ToolCodePreview(MarkdownBlock.CodeBlock("diff", diff), path)
    }
    if (name == "read" && !needsMessageReader(text)) {
        val window = sessionReadWindow()
        val code = window?.lines?.joinToString("\n") ?: text.takeIf { it.isNotBlank() } ?: return null
        return ToolCodePreview(MarkdownBlock.CodeBlock(language.orEmpty(), code), path, window?.first, true)
    }
    return content?.takeIf { it.isNotEmpty() }?.let {
        ToolCodePreview(MarkdownBlock.CodeBlock(language.orEmpty(), it), path)
    }
}

/** Use verified offsets. The original patch format defaults unplaced snippets to line one. */
internal fun ChatFileChange.unifiedPatch(): String? {
    if (added == null || removed == null || hunks.any { it.limited || it.preview != null } ||
        hunks.none { it.rows.isNotEmpty() }) return null
    val file = path.patchName().trimStart('/')
    if (file.isBlank() || file.any(Char::isISOControl) || ".." in file.split('/')) return null
    return buildString {
        appendLine(if (created) "--- /dev/null" else "--- a/$file")
        appendLine(if (deleted) "+++ /dev/null" else "+++ b/$file")
        for (hunk in hunks) {
            if (hunk.rows.isEmpty()) continue
            val old = hunk.rows.count { !it.startsWith('+') }
            val new = hunk.rows.count { !it.startsWith('-') }
            val oldStart = if (old == 0) 0 else hunk.oldStart ?: 1
            val newStart = if (new == 0) 0 else hunk.newStart ?: 1
            appendLine("@@ -$oldStart,$old +$newStart,$new @@")
            for (row in hunk.rows) appendLine(row)
        }
    }
}

fun chatDiffCounts(oldText: String?, newText: String): Pair<Int, Int>? {
    val rows = diffRows(oldText.orEmpty(), newText, 2 * MAX_DIFF_LINES) ?: return null
    return rows.count { it.startsWith('+') } to rows.count { it.startsWith('-') }
}

/** Derive counts, display and clipboard rows from the same bounded LCS. */
private fun diffRows(old: String, new: String, remainingLines: Int): List<String>? {
    if (old.length > MAX_DIFF_CHARS || new.length > MAX_DIFF_CHARS - old.length) return null
    val a = old.diffLines()
    val b = new.diffLines()
    if (a.size > MAX_DIFF_LINES || b.size > MAX_DIFF_LINES || a.size + b.size > remainingLines ||
        a.any { it.length > MAX_DIFF_LINE_CHARS } || b.any { it.length > MAX_DIFF_LINE_CHARS }) return null
    if (a == b) return emptyList()
    val lcs = Array(a.size + 1) { IntArray(b.size + 1) }
    for (i in a.indices.reversed()) {
        for (j in b.indices.reversed()) {
            lcs[i][j] = if (a[i] == b[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        }
    }
    return buildList {
        var i = 0
        var j = 0
        while (i < a.size || j < b.size) {
            when {
                i == a.size -> add("+" + b[j++])
                j == b.size -> add("-" + a[i++])
                a[i] == b[j] -> {
                    add(" " + a[i++])
                    j++
                }
                lcs[i + 1][j] >= lcs[i][j + 1] -> add("-" + a[i++])
                else -> add("+" + b[j++])
            }
        }
    }
}

private fun String.diffLines(): List<String> {
    if (isEmpty()) return emptyList()
    val lines = split('\n', limit = MAX_DIFF_LINES + 2).map { it.removeSuffix("\r") }
    return if (lines.last() == "") lines.dropLast(1) else lines
}

private fun Any?.diffEntries(): List<JSONObject> {
    val raw = when (this) {
        is JSONObject -> opt("diffs")
        is Map<*, *> -> get("diffs")
        else -> null
    }
    val limit = MAX_DIFF_HUNKS + 1
    val entries = when (raw) {
        is JSONArray -> List(minOf(limit, raw.length())) { raw.opt(it) }
        is List<*> -> raw.take(limit)
        else -> return emptyList()
    }
    return entries.mapNotNull { entry ->
        when (entry) {
            is JSONObject -> entry
            is Map<*, *> -> JSONObject().apply {
                for (key in listOf("path", "oldText", "newText")) (entry[key] as? String)?.let { put(key, it) }
                if ("oldText" in entry && (entry["oldText"] == null || entry["oldText"] === JSONObject.NULL)) {
                    put("oldText", JSONObject.NULL)
                }
            }
            else -> null
        }
    }
}

private fun String.toJsonObjectOrNull(): JSONObject? =
    if (length > 1_048_576) null else runCatching { JSONObject(this) }.getOrNull()

private fun JSONObject.string(key: String): String? =
    opt(key) as? String

private fun JSONObject.nonBlankString(key: String): String? =
    string(key)?.takeIf { it.isNotBlank() }

private fun String.patchName() = removePrefix("/root/workspace/").removePrefix("./")

private data class PatchFile(val operation: String, val path: String)

/** Paths proposed for approval, without implying the tool has run or changed any files. */
fun chatPatchPaths(input: String): List<String> = parsePatchFiles(input).map { it.path }.distinct()

private fun parsePatchFiles(input: String): List<PatchFile> = REGEX_PATCH_PATH.findAll(input)
    .map { PatchFile(it.groupValues[1], it.groupValues[2].trim()) }
    .filter { it.path.isNotEmpty() }
    .take(MAX_DIFF_HUNKS)
    .toList()

private fun Any?.operation(): String? = when (this) {
    is JSONObject -> string("operation")
    is Map<*, *> -> get("operation") as? String
    else -> null
}?.takeIf { it.isNotBlank() }

private const val SUMMARY_LIMIT = 180
private const val MAX_DIFF_LINES = 400
private const val MAX_DIFF_CHARS = 65_536
private const val MAX_DIFF_LINE_CHARS = 1024
private const val MAX_DIFF_HUNKS = 64
private const val MAX_MEDIA_ROWS = 20
private val FILE_TOOLS = setOf("edit", "write", "apply_patch", "str_replace_editor")
private val REGEX_PATCH_PATH = Regex("(?m)^\\*\\*\\* (Add File|Update File|Delete File|Move to): (.+)$")

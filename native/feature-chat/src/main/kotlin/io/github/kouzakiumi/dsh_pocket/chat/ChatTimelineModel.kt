package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import org.json.JSONArray
import org.json.JSONObject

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
fun chatTimelineKeys(items: List<ChatItem>): List<String> {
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

/** Best-effort one-line tool summary without interpreting tool output. */
fun chatToolSummary(tool: ToolChatItem): ChatToolSummary {
    val args = tool.arguments.toJsonObjectOrNull()
    val detail = args?.nonBlankString("command")
        ?: args?.nonBlankString("file_path")
        ?: args?.nonBlankString("path")
        ?: args?.nonBlankString("pattern")
        ?: args?.nonBlankString("description")
        ?: args?.nonBlankString("query")
        ?: args?.nonBlankString("url")
        ?: tool.arguments.takeIf { it.isNotBlank() }?.replace('\n', ' ')?.take(SUMMARY_LIMIT)
    return ChatToolSummary(tool.name, detail)
}

/** One file row in a change card. Counts are absent when a diff is too large. */
data class ChatFileChange(
    val path: String,
    val added: Int?,
    val removed: Int?,
    val created: Boolean,
    val deleted: Boolean,
)

/** Extracts bounded file-change rows from edit/write/apply_patch results. */
fun chatFileChanges(tool: ToolChatItem): List<ChatFileChange> {
    if (tool.status != ToolStatus.SUCCEEDED) return emptyList()
    if (tool.name !in FILE_TOOLS) return emptyList()
    val args = tool.arguments.toJsonObjectOrNull()
    val argumentPath = args?.nonBlankString("file_path") ?: args?.nonBlankString("path")
    val patchFiles = if (tool.name == "apply_patch") {
        args?.string("input")?.let(::parsePatchFiles).orEmpty()
    } else {
        emptyList()
    }
    val patchOperations = patchFiles.associate { it.path to it.operation }
    val operation = tool.meta.operation()
    val editorCommand = args?.nonBlankString("command")
    val diffs = tool.meta.diffEntries()
    if (diffs.isEmpty()) {
        if (tool.name == "apply_patch") {
            return patchFiles.take(MAX_FILE_ROWS).map { file ->
                ChatFileChange(
                    path = file.path,
                    added = null,
                    removed = null,
                    created = file.operation == "Add File",
                    deleted = file.operation == "Delete File",
                )
            }
        }
        val oldText = args?.string("old_string") ?: args?.string("old_str")
        val newText = args?.string("new_string")
            ?: args?.string("new_str")
            ?: args?.string("content")
            ?: args?.string("file_text")
            ?: return emptyList()
        val path = argumentPath ?: return emptyList()
        val fileOperation = operation ?: editorCommand
        return listOf(
            path.toFileChange(
                oldText = oldText,
                newText = newText,
                created = fileOperation == "create",
                deleted = fileOperation == "delete",
            ),
        )
    }
    val grouped = LinkedHashMap<String, ChatFileChange>()
    for (diff in diffs) {
        val newText = diff.string("newText") ?: continue
        val path = diff.nonBlankString("path")
            ?: if (patchFiles.size == 1) patchFiles.single().path else argumentPath
            ?: continue
        val fileOperation = patchOperations[path] ?: operation ?: editorCommand
        val change = path.toFileChange(
            oldText = diff.string("oldText"),
            newText = newText,
            created = fileOperation == "create" || fileOperation == "Add File",
            deleted = fileOperation == "delete" || fileOperation == "Delete File",
        )
        val previous = grouped[path]
        grouped[path] = if (previous == null) change else previous.copy(
            added = sumCounts(previous.added, change.added),
            removed = sumCounts(previous.removed, change.removed),
            created = previous.created || change.created,
            deleted = previous.deleted && change.deleted,
        )
    }
    return grouped.values.take(MAX_FILE_ROWS)
}

private fun sumCounts(left: Int?, right: Int?): Int? =
    if (left == null || right == null) null else left + right

/** Added/removed line counts, or null above the bounded LCS budget. */
fun chatDiffCounts(oldText: String?, newText: String): Pair<Int, Int>? {
    val oldLines = oldText.diffLines()
    val newLines = newText.diffLines()
    if (oldLines.size > MAX_DIFF_LINES || newLines.size > MAX_DIFF_LINES) return null
    if (oldText == null) return newLines.size to 0
    if (oldLines == newLines) return 0 to 0
    val lcs = Array(oldLines.size + 1) { IntArray(newLines.size + 1) }
    for (i in oldLines.indices.reversed()) {
        for (j in newLines.indices.reversed()) {
            lcs[i][j] = if (oldLines[i] == newLines[j]) {
                lcs[i + 1][j + 1] + 1
            } else {
                maxOf(lcs[i + 1][j], lcs[i][j + 1])
            }
        }
    }
    val common = lcs[0][0]
    return (newLines.size - common) to (oldLines.size - common)
}

private fun String.toFileChange(
    oldText: String?,
    newText: String,
    created: Boolean = false,
    deleted: Boolean = false,
): ChatFileChange {
    val counts = chatDiffCounts(oldText, newText)
    return ChatFileChange(
        path = this,
        added = counts?.first,
        removed = counts?.second,
        created = created,
        deleted = deleted,
    )
}

private fun String?.diffLines(): List<String> {
    if (this.isNullOrEmpty()) return emptyList()
    val lines = split('\n').map { it.removeSuffix("\r") }
    return if (lines.lastOrNull() == "") lines.dropLast(1) else lines
}

private fun Any?.diffEntries(): List<JSONObject> {
    val raw = when (this) {
        is JSONObject -> opt("diffs")
        is Map<*, *> -> get("diffs")
        else -> null
    }
    val array = when (raw) {
        is JSONArray -> raw
        is List<*> -> JSONArray().apply {
            raw.forEach { entry ->
                when (entry) {
                    is JSONObject -> put(entry)
                    is Map<*, *> -> put(JSONObject(entry.entries.associate { (key, value) ->
                        require(key is String)
                        key to value
                    }))
                }
            }
        }
        else -> return emptyList()
    }
    val out = ArrayList<JSONObject>()
    for (index in 0 until array.length()) {
        val entry = array.opt(index) as? JSONObject ?: continue
        if (entry.has("newText")) out.add(entry)
    }
    return out
}

private fun String.toJsonObjectOrNull(): JSONObject? = runCatching { JSONObject(this) }.getOrNull()

private fun JSONObject.string(key: String): String? =
    opt(key) as? String

private fun JSONObject.nonBlankString(key: String): String? =
    string(key)?.takeIf { it.isNotBlank() }

private data class PatchFile(val operation: String, val path: String)

private fun parsePatchFiles(input: String): List<PatchFile> = REGEX_PATCH_PATH.findAll(input)
    .map { PatchFile(it.groupValues[1], it.groupValues[2].trim()) }
    .filter { it.path.isNotEmpty() }
    .toList()

private fun Any?.operation(): String? = when (this) {
    is JSONObject -> string("operation")
    is Map<*, *> -> get("operation") as? String
    else -> null
}?.takeIf { it.isNotBlank() }

private const val SUMMARY_LIMIT = 180
private const val MAX_DIFF_LINES = 400
private const val MAX_FILE_ROWS = 20
private val FILE_TOOLS = setOf("edit", "write", "apply_patch", "str_replace_editor")
private val REGEX_PATCH_PATH = Regex("(?m)^\\*\\*\\* (Add File|Update File|Delete File|Move to): (.+)$")

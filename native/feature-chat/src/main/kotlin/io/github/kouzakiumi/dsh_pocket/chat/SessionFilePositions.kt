package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import org.json.JSONArray
import org.json.JSONObject

private const val MAX_WINDOW_LINES = 4096
private const val MAX_WINDOW_CHARS = 262144
private const val LAST_LINE = Int.MAX_VALUE - MAX_WINDOW_LINES * 2
private val numbered = Regex("""^(\d{1,10}): ?(.*)$""")

internal class SessionReadWindow(val first: Int, val lines: MutableList<String>)

private fun Any?.property(key: String): Any? = when (this) {
    is JSONObject -> opt(key)
    is Map<*, *> -> get(key)
    else -> null
}

/** Only a contiguous numbered read can establish a source position. Never reopen the path. */
internal fun ToolChatItem.sessionReadWindow(): SessionReadWindow? {
    if (name != "read" || status != ToolStatus.SUCCEEDED) return null
    var first: Int? = null
    val lines = mutableListOf<String>()
    var chars = 0
    fun accept(number: Int?, text: String?): Boolean {
        if (number == null || number !in 1..LAST_LINE || text == null || text.length > MAX_WINDOW_CHARS - chars ||
            lines.size == MAX_WINDOW_LINES || '\n' in text) return false
        if (first == null) first = number
        if (number != checkNotNull(first) + lines.size) return false
        chars += text.length
        lines += text.removeSuffix("\r")
        return true
    }
    val entries = when (val source = meta.property("lines")) {
        is JSONArray -> (0 until source.length()).asSequence().map { source.opt(it) }
        is List<*> -> source.asSequence()
        else -> emptySequence()
    }
    for (row in entries) {
        val n = row.property("number")
        if (!accept(if (n is Int || n is Long) n.toString().toIntOrNull() else null, row.property("text") as? String))
            return null
    }
    if (first == null) for (line in resultText.lineSequence()) {
        val match = numbered.matchEntire(line)
        if (match == null) {
            if (first != null) break
            continue
        }
        if (!accept(match.groupValues[1].toIntOrNull(), match.groupValues[2])) return null
    }
    return first?.let { SessionReadWindow(it, lines) }
}

private fun List<String>.uniqueAt(needle: List<String>, from: Int): Int? {
    if (needle.isEmpty()) return null
    var found: Int? = null
    for (i in from..(size - needle.size)) {
        if (get(i) != needle.first() || !needle.indices.all { get(i + it) == needle[it] }) continue
        if (found != null) return null
        found = i
    }
    return found
}

private fun ChatFileHunk.side(exclude: Char) = rows.filterNot { it.startsWith(exclude) }.map { it.drop(1) }

/** A local reconstruction from the loaded tools, as in turn_summary.dart. Lose a window rather
 * than place an ambiguous hunk or carry a read across an untracked mutation. */
internal class SessionFilePositions {
    private val known = linkedMapOf<String, SessionReadWindow>()

    private fun keep(path: String, window: SessionReadWindow?) {
        known.remove(path)
        if (window == null || window.lines.size > MAX_WINDOW_LINES || window.lines.sumOf { it.length } > MAX_WINDOW_CHARS) return
        if (known.size >= 16) known.remove(known.keys.first())
        known[path] = window
    }

    fun apply(tool: ToolChatItem): List<ChatFileChange> {
        if (tool.status != ToolStatus.SUCCEEDED) return emptyList()
        when (tool.name) {
            "bash", "pwsh", "shell", "run_code", "apply_patch" -> {
                known.clear()
                return chatFileChanges(tool)
            }
            "read", "edit", "write", "str_replace_editor" -> Unit
            else -> {
                val changes = chatFileChanges(tool)
                if (changes.isNotEmpty()) known.clear()
                return changes
            }
        }
        val args = if (tool.arguments.length <= 1_048_576) runCatching { JSONObject(tool.arguments) }.getOrNull() else null
        val path = ((tool.meta.property("path") ?: args?.opt("file_path") ?: args?.opt("path") ?: args?.opt("Path")) as? String)?.sessionPath()
        if (tool.name == "read") {
            if (!path.isNullOrBlank()) keep(path, tool.sessionReadWindow())
            return emptyList()
        }
        val body = when {
            tool.name == "write" -> (args?.opt("content") ?: args?.opt("Content")) as? String
            args?.opt("command") == "create" -> args.opt("file_text") as? String
            else -> null
        }
        val changes = chatFileChanges(tool)
        if (changes.isEmpty() && args?.opt("command") != "view") {
            if (path == null) known.clear() else known.remove(path)
        }
        return changes.map { change ->
            val name = change.path.sessionPath()
            val window = known.remove(name)
            val written = body?.takeIf { name == path && it.length <= MAX_WINDOW_CHARS }?.let {
                SessionReadWindow(1, it.removeSuffix("\n").split('\n', limit = MAX_WINDOW_LINES + 1)
                    .map { line -> line.removeSuffix("\r") }.toMutableList())
            }?.takeIf { it.lines.size <= MAX_WINDOW_LINES }
            val updated = when {
                change.created || change.deleted || change.added == null -> null
                window != null -> place(change, window, after = false)
                else -> null
            }
            val result = updated ?: written?.takeUnless { change.created }?.let { place(change, it, after = true) }
            keep(name, written ?: window?.takeIf { updated != null })
            result ?: change
        }
    }

    private fun place(change: ChatFileChange, window: SessionReadWindow, after: Boolean): ChatFileChange? {
        var delta = 0
        var from = 0
        val hunks = change.hunks.map { hunk ->
            if (hunk.limited || hunk.preview != null || hunk.rows.isEmpty()) return null
            if (hunk.oldStart != null && hunk.newStart != null) return@map hunk
            val old = hunk.side('+')
            val new = hunk.side('-')
            val at = when {
                after -> window.lines.uniqueAt(new, from)
                hunk.newStart != null && old.isEmpty() -> (hunk.newStart - window.first).takeIf { it in from..window.lines.size }
                else -> window.lines.uniqueAt(old, 0)?.takeIf { it >= from }
            } ?: return null
            val start = window.first + at
            if (start - delta <= 0) return null
            if (!after) {
                window.lines.subList(at, at + old.size).clear()
                window.lines.addAll(at, new)
            }
            val placed = hunk.copy(oldStart = if (old.isEmpty()) null else start - delta, newStart = start)
            from = at + new.size
            delta += new.size - old.size
            placed
        }
        return change.copy(hunks = hunks)
    }
}

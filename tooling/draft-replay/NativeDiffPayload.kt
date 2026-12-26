package io.github.kouzakiumi.dsh_pocket.nativeui

internal data class NativeDiffRow(val kind: String, val text: String, val oldNo: Int?, val newNo: Int?)

internal data class NativeDiffFile(
    val name: String,
    val directory: String,
    val facts: String,
    val semantics: String,
    val complete: Boolean,
    val change: String,
)

/** Only display data crosses the channel. Dart retains the original paths and patches. */
internal class NativeDiffPayload(
    val index: Int,
    val wrap: Boolean,
    val labels: Map<String, String>,
    val colors: Map<String, Int>,
    val files: List<NativeDiffFile>,
) {
    companion object {
        private val labels = listOf("title", "summary", "back", "copyPatch", "copyPath", "wrapLabel", "noWrapLabel", "empty")
        private val colors = listOf("surface", "primary", "active", "activeText", "well", "text", "number",
            "hunkBg", "hunkFg", "addBg", "addFg", "delBg", "delFg", "muted")

        fun parse(value: Any?): NativeDiffPayload? {
            val args = value as? Map<*, *> ?: return null
            val files = args["files"] as? List<*> ?: return null
            val index = args["index"] as? Int ?: return null
            val wrap = args["wrap"] as? Boolean ?: return null
            if (index !in files.indices) return null
            val strings = labels.associateWith { key ->
                (args[key] as? String)?.takeIf { it.length in 1..1024 } ?: return null
            }
            val palette = args["colors"] as? Map<*, *> ?: return null
            val theme = colors.associateWith { key ->
                when (val color = palette[key]) {
                    is Int -> color
                    is Long -> color.takeIf { it in 0..0xffffffffL }?.toInt() ?: return null
                    else -> return null
                }
            }
            val parsed = files.map { raw ->
                val file = raw as? Map<*, *> ?: return null
                val name = file["name"] as? String ?: return null
                val directory = file["directory"] as? String ?: return null
                val facts = file["facts"] as? String ?: return null
                val semantics = file["semantics"] as? String ?: return null
                val change = file["change"] as? String ?: ""
                if (name.isEmpty() || semantics.isEmpty() ||
                    listOf(name, directory, facts, semantics, change).any { it.length > 4096 }) return null
                val complete = file["complete"] as? Boolean ?: return null
                NativeDiffFile(name, directory, facts, semantics, complete, change)
            }
            return NativeDiffPayload(index, wrap, strings, theme, parsed)
        }
    }
}

/** A selection owns its stream even if the user switches A → B → A. */
internal class NativeDiffRows(val index: Int, val revision: Int) {
    private val lines = ArrayList<NativeDiffRow>()
    val rows: List<NativeDiffRow> get() = lines
    var complete = false
        private set

    fun append(value: Any?): Boolean {
        val args = value as? Map<*, *> ?: return false
        if (complete || args["index"] != index || args["revision"] != revision) return false
        val last = args["last"] as? Boolean ?: return false
        val batch = args["rows"] as? List<*> ?: return false
        if (batch.size > 512 || (batch.isEmpty() && !last)) return false
        var remaining = 64000
        val parsed = batch.map { line ->
            if (line !is List<*> || line.size != 4) return false
            val kind = line[0] as? String ?: return false
            val text = line[1] as? String ?: return false
            when (kind) {
                "context", "add", "del", "hunk" -> Unit
                else -> return false
            }
            if (text.length > 16000 || text.length > remaining) return false
            remaining -= text.length
            for (i in 2..3) {
                val number = line[i]
                if (number != null && (number !is Int || number < 0)) return false
            }
            NativeDiffRow(kind, text, line[2] as Int?, line[3] as Int?)
        }
        lines.addAll(parsed)
        complete = last
        return true
    }
}

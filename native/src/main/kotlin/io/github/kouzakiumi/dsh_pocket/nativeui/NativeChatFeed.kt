package io.github.kouzakiumi.dsh_pocket.nativeui

/** A single dialog's text projection. Revisions refer to the last accepted list.
 * A malformed splice never partially modifies an already visible conversation. */
class NativeChatFeed(val token: Int, initial: NativeChatPayload) {
    var rows: List<NativeChatRow> = initial.rows
        private set
    /** Only the prefix before this offset is guaranteed unchanged by the last accepted patch. */
    var changedFrom: Int = 0
        private set
    var subtitle: String = initial.labels.getValue("subtitle")
        private set
    private var revision = 0
    // Measured in UTF-16 units, as in Dart. Only an accepted patch changes
    // this count. Appending one token need not revisit every historical row.
    private var chars = initial.rows.sumOf { it.text.length }

    /** Search results retain the same row objects as the full window.
     * A recycled or replaced view must never select a different equal row. */
    fun quoteSelection(row: NativeChatRow): Map<String, Int>? {
        val index = rows.indexOfFirst { it === row }
        if (index < 0) return null
        return mapOf("revision" to revision, "quoteIndex" to index)
    }

    fun update(patch: Map<*, *>): Boolean {
        if (patch["token"] != token || patch["revision"] != revision + 1) return false
        val replaceLast = "dropAndReplace" in patch
        if (replaceLast && "drop" in patch) return false
        val sliding = replaceLast || "drop" in patch
        if (sliding && ("start" in patch || "delete" in patch || "append" in patch)) return false
        val start = if (sliding) 0 else patch["start"] as? Int ?: return false
        val sub = patch["subtitle"] as? String ?: return false
        if (sub.length !in 1..512) return false
        if ("append" in patch) {
            if ("delete" in patch || "rows" in patch) return false
            val suffix = patch["append"] as? String ?: return false
            val old = rows.getOrNull(start) ?: return false
            if (suffix.length !in 1..(16000 - old.text.length) ||
                chars + suffix.length > 240000) return false
            chars += suffix.length
            rows = rows.toMutableList().also { it[start] = old.copy(text = old.text + suffix) }
        } else {
            val countKey = when {
                replaceLast -> "dropAndReplace"
                sliding -> "drop"
                else -> "delete"
            }
            val delete = patch[countKey] as? Int ?: return false
            val inserted = patch["rows"] as? List<*> ?: return false
            // During a slide the old draft may have changed in the same
            // revision. Keep [delete, end) by identity, then add the new tail.
            val end = if (replaceLast) rows.lastIndex else rows.size
            if (sliding && (delete !in 1 until end || inserted.isEmpty())) return false
            if (start !in 0..end || delete !in 0..(end - start) ||
                inserted.size > 500 - (end - delete)) return false
            if (delete != 0 || inserted.isNotEmpty()) {
                val next = ArrayList<NativeChatRow>(end - delete + inserted.size)
                if (sliding) next.addAll(rows.subList(delete, end))
                else next.addAll(rows.subList(0, start))
                var size = chars
                if (replaceLast) size -= rows.last().text.length
                for (i in start until start + delete) size -= rows[i].text.length
                for (value in inserted) {
                    val row = NativeChatRow.parse(value) ?: return false
                    size += row.text.length
                    if (size > 240000) return false
                    next.add(row)
                }
                if (!sliding) next.addAll(rows.subList(start + delete, rows.size))
                if (start == 0 && delete == rows.size && rows.size > 1 && next.size > 1) {
                    retainWindowOverlap(next)
                }
                chars = size
                rows = next
            }
        }
        changedFrom = start
        subtitle = sub
        revision++
        return true
    }

    // Dart sends a single splice with equal ends omitted. A front trim plus
    // append can therefore arrive as a complete replacement. Find the longest
    // old suffix matching the new prefix in linear time even for repeated rows.
    private fun retainWindowOverlap(next: MutableList<NativeChatRow>) {
        // Equal ends would have been omitted by the sender. Treat such an
        // explicit replacement as fresh rows, even if a shorter slide fits.
        if (rows.first() == next.first() || rows.last() == next.last()) return
        val prefix = IntArray(next.size)
        fun advance(length: Int, row: NativeChatRow): Int {
            var n = length
            while (n > 0 && (n == next.size || next[n] != row)) n = prefix[n - 1]
            return if (next[n] == row) n + 1 else n
        }
        for (i in 1 until next.size) prefix[i] = advance(prefix[i - 1], next[i])
        var overlap = 0
        for (row in rows) overlap = advance(overlap, row)
        for (i in 0 until overlap) next[i] = rows[rows.size - overlap + i]
    }
}

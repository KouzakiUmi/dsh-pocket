package io.github.kouzakiumi.dsh_pocket.nativeui

/** A single dialog's text projection. Revisions refer to the last accepted list.
 * A malformed splice never partially modifies an already visible conversation. */
class NativeChatFeed(val token: Int, initial: NativeChatPayload) {
    var rows: List<NativeChatRow> = initial.rows
        private set
    var subtitle: String = initial.labels.getValue("subtitle")
        private set
    private var revision = 0

    fun update(patch: Map<*, *>): Boolean {
        if (patch["token"] != token || patch["revision"] != revision + 1) return false
        val start = patch["start"] as? Int ?: return false
        val sub = patch["subtitle"] as? String ?: return false
        if (sub.length !in 1..512) return false
        if ("append" in patch) {
            if ("delete" in patch || "rows" in patch) return false
            val suffix = patch["append"] as? String ?: return false
            val old = rows.getOrNull(start) ?: return false
            if (suffix.length !in 1..(16000 - old.text.length) ||
                rows.sumOf { it.text.length } + suffix.length > 240000) return false
            rows = rows.toMutableList().also { it[start] = old.copy(text = old.text + suffix) }
        } else {
            val delete = patch["delete"] as? Int ?: return false
            val inserted = patch["rows"] as? List<*> ?: return false
            if (start !in 0..rows.size || delete !in 0..(rows.size - start) ||
                inserted.size > 500 - (rows.size - delete)) return false
            if (delete != 0 || inserted.isNotEmpty()) {
                val next = ArrayList<NativeChatRow>(rows.size - delete + inserted.size)
                next.addAll(rows.subList(0, start))
                for (value in inserted) next.add(NativeChatRow.parse(value) ?: return false)
                next.addAll(rows.subList(start + delete, rows.size))
                if (next.sumOf { it.text.length } > 240000) return false
                rows = next
            }
        }
        subtitle = sub
        revision++
        return true
    }
}

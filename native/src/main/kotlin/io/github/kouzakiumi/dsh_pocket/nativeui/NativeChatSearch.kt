package io.github.kouzakiumi.dsh_pocket.nativeui

import java.util.IdentityHashMap

/** Search results for one non-empty, trimmed term in a single reader window. */
internal class NativeChatSearch(
    private val term: String,
    private val textMatches: (String, Int) -> Boolean = { text, start ->
        text.indexOf(term, startIndex = start, ignoreCase = true) >= 0
    },
) {
    // Identical text can belong to different quote targets. Only reuse a
    // decision for the very same row, except for a verified text extension.
    private var hits = IdentityHashMap<NativeChatRow, Boolean>()

    fun rebuild(rows: List<NativeChatRow>): List<NativeChatRow> = rebuild(rows, -1, null)

    // An append can target a middle row. Check its prefix and still account
    // for every other changed identity in the untrusted suffix.
    private fun rebuild(
        rows: List<NativeChatRow>,
        changedFrom: Int,
        before: NativeChatRow?,
    ): List<NativeChatRow> {
        val next = IdentityHashMap<NativeChatRow, Boolean>(rows.size)
        val shown = rows.filterIndexed { index, row ->
            val hit = hits[row] ?: if (index == changedFrom && before != null) {
                matches(row, before, hits[before])
            } else matches(row)
            next[row] = hit
            hit
        }
        hits = next
        return shown
    }

    private fun matches(row: NativeChatRow, before: NativeChatRow? = null, oldHit: Boolean? = null): Boolean {
        if (before != null && oldHit != null && row.author == before.author && row.text.startsWith(before.text)) {
            // A hit in the old text or author survives. A new hit can start
            // just before the join, including inside a UTF-16 surrogate pair.
            if (oldHit) return true
            val start = (before.text.length - term.length + 1).coerceAtLeast(0)
            return textMatches(row.text, start)
        }
        return row.author.contains(term, ignoreCase = true) || textMatches(row.text, 0)
    }

    fun update(
        previous: List<NativeChatRow>,
        rows: List<NativeChatRow>,
        shown: List<NativeChatRow>,
        changedFrom: Int,
    ): List<NativeChatRow> {
        if (previous === rows) return shown
        // The feed guarantees the unchanged prefix. A tail splice may
        // replace a draft and append several rows in the same revision.
        if (changedFrom >= 0 && changedFrom in previous.lastIndex..previous.size && changedFrom <= rows.size) {
            return replaceEdges(previous, rows, shown, 0, changedFrom)
        }
        if (changedFrom == 0 && rows.isNotEmpty()) {
            val drop = previous.indexOfFirst { it === rows.first() }
            if (drop > 0) {
                var kept = 0
                while (kept < rows.size && drop + kept < previous.size && previous[drop + kept] === rows[kept]) {
                    kept++
                }
                // Both drop and dropAndReplace keep the middle by identity.
                if (drop + kept >= previous.lastIndex) {
                    return replaceEdges(previous, rows, shown, drop, kept)
                }
            }
        }
        val next = rebuild(rows, changedFrom, previous.getOrNull(changedFrom))
        return if (next.size == shown.size && next.indices.all { next[it] === shown[it] }) shown else next
    }

    /** Remove a head and at most one draft. No new result list for invisible changes. */
    private fun replaceEdges(
        previous: List<NativeChatRow>,
        rows: List<NativeChatRow>,
        shown: List<NativeChatRow>,
        drop: Int,
        kept: Int,
    ): List<NativeChatRow> {
        var firstHit = 0
        for (i in 0 until drop) if (hits.remove(previous[i]) == true) firstHit++
        val draft = previous.getOrNull(drop + kept)
        val draftHit = draft?.let { hits.remove(it) }
        val end = if (draftHit == true) shown.size - 1 else shown.size
        fun retainedHits(): ArrayList<NativeChatRow> {
            val result = ArrayList<NativeChatRow>(end - firstHit + rows.size - kept)
            for (i in firstHit until end) result.add(shown[i])
            return result
        }

        var next: ArrayList<NativeChatRow>? = null
        for (i in kept until rows.size) {
            val row = rows[i]
            val hit = if (i == kept) matches(row, draft, draftHit) else matches(row)
            hits[row] = hit
            if (hit) {
                if (next == null) next = retainedHits()
                next.add(row)
            }
        }
        return next ?: if (firstHit == 0 && end == shown.size) shown else retainedHits()
    }
}

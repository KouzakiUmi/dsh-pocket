package io.github.kouzakiumi.dsh_pocket.shell

internal data class NativeSettingsHit(
    val id: String,
    val title: String,
    val detail: String,
    val feature: Boolean,
    val enabled: Boolean,
    val synonym: String?,
    val score: Int,
)

/** One catalog, ranked across the supported languages. The search input stays local. */
internal class NativeSettingsSearchIndex(private val entries: List<Entry>) {
    data class Synonym(val text: String, val normalized: String = normalizeQuery(text))
    data class Words(val title: String, val path: String, val synonyms: List<Synonym>)
    data class Entry(
        val id: String,
        val title: String,
        val words: List<Words>,
        val detail: String = "",
        val feature: Boolean = false,
        val enabled: Boolean = true,
        val bonus: Int = 0,
    )
    private data class Match(val score: Int, val synonym: String?)

    fun search(query: String): List<NativeSettingsHit> {
        val q = normalizeQuery(query)
        if (q.isEmpty()) return emptyList()
        val hits = ArrayList<NativeSettingsHit>(entries.size)
        for (entry in entries) {
            val best = bestMatch(q, entry.words) ?: continue
            hits.add(
                NativeSettingsHit(
                    id = entry.id,
                    title = entry.title,
                    detail = entry.detail,
                    feature = entry.feature,
                    enabled = entry.enabled,
                    synonym = best.synonym,
                    score = best.score + if (entry.feature) 0 else entry.bonus,
                ),
            )
        }
        // The stable sort keeps catalog order for ties, including the cutoff.
        hits.sortByDescending { it.score }
        return hits.take(SEARCH_LIMIT)
    }

    private fun bestMatch(query: String, languages: List<Words>): Match? {
        var best: Match? = null
        fun take(score: Int, synonym: String? = null) {
            if (best == null || score > best!!.score) best = Match(score, synonym)
        }
        for (words in languages) {
            when {
                words.title == query -> take(100)
                words.title.startsWith(query) -> take(80)
                words.title.contains(query) -> take(60)
            }
            for (synonym in words.synonyms) {
                if (synonym.normalized.isEmpty()) continue
                when {
                    synonym.normalized == query -> take(50, synonym.text)
                    synonym.normalized.contains(query) -> take(40, synonym.text)
                }
            }
            if (words.path.contains(query)) take(20)
        }
        return best
    }

    companion object {
        private const val SEARCH_LIMIT = 20
        private val diacriticFold = mapOf(
            'à' to 'a', 'á' to 'a', 'â' to 'a', 'ã' to 'a', 'ä' to 'a', 'å' to 'a',
            'ç' to 'c',
            'è' to 'e', 'é' to 'e', 'ê' to 'e', 'ë' to 'e',
            'ì' to 'i', 'í' to 'i', 'î' to 'i', 'ï' to 'i',
            'ñ' to 'n',
            'ò' to 'o', 'ó' to 'o', 'ô' to 'o', 'õ' to 'o', 'ö' to 'o',
            'ù' to 'u', 'ú' to 'u', 'û' to 'u', 'ü' to 'u',
            'ý' to 'y', 'ÿ' to 'y',
            'ё' to 'е',
        )

        fun normalizeQuery(text: String): String {
            val out = StringBuilder(text.length)
            var offset = 0
            while (offset < text.length) {
                val codePoint = Character.codePointAt(text, offset)
                offset += Character.charCount(codePoint)
                if (codePoint == 0x3000 || codePoint in 0x0300..0x036f) continue
                val folded = if (codePoint in 0xff01..0xff5e) codePoint - 0xfee0 else codePoint
                // Match Dart String.trim and per-rune lowercasing. In particular,
                // a pasted BOM is whitespace and İ becomes a single i.
                if (folded in 9..13 || folded == 0x85 || folded == 0xfeff || Character.isSpaceChar(folded)) continue
                val lower = Character.toLowerCase(folded)
                if (Character.isBmpCodePoint(lower)) {
                    val c = lower.toChar()
                    out.append(diacriticFold[c] ?: c)
                } else {
                    out.appendCodePoint(lower)
                }
            }
            return out.toString()
        }
    }
}

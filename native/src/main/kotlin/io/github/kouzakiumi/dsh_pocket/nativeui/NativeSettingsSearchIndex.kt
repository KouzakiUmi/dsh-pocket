package io.github.kouzakiumi.dsh_pocket.nativeui

data class NativeSettingsHit(
    val id: String,
    val title: String,
    val detail: String,
    val feature: Boolean,
    val enabled: Boolean,
    val synonym: String?,
    val score: Int,
)

/** Local, deterministic equivalent of the Dart settings search index. */
class NativeSettingsSearchIndex(entries: List<*>) {
    private data class Synonym(val text: String, val normalized: String)
    private data class Words(val title: String, val path: String, val synonyms: List<Synonym>)
    private data class Entry(
        val id: String,
        val title: String,
        val detail: String,
        val feature: Boolean,
        val enabled: Boolean,
        val bonus: Int,
        val words: List<Words>,
    )
    private data class Match(val score: Int, val synonym: String?)

    private val entries: List<Entry>

    init {
        val valid = ArrayList<Entry>(entries.size)
        val ids = HashSet<String>(entries.size)
        entry@ for (raw in entries) {
            val map = raw as? Map<*, *> ?: continue
            val id = (map["id"] as? String)?.takeIf { it.isNotBlank() } ?: continue
            val title = map["title"] as? String ?: continue
            val detail = map["detail"] as? String ?: continue
            val feature = map["feature"] as? Boolean ?: continue
            val enabled = map["enabled"] as? Boolean ?: continue
            val bonus = map["bonus"] as? Int ?: continue
            val rawWords = map["words"] as? List<*> ?: continue
            val words = ArrayList<Words>(rawWords.size)
            for (rawWord in rawWords) {
                val word = rawWord as? Map<*, *> ?: continue@entry
                val wordTitle = word["title"] as? String ?: continue@entry
                val path = word["path"] as? String ?: continue@entry
                val rawSynonyms = word["synonyms"] as? List<*> ?: continue@entry
                val synonyms = ArrayList<Synonym>(rawSynonyms.size)
                for (rawSynonym in rawSynonyms) {
                    val synonym = rawSynonym as? Map<*, *> ?: continue@entry
                    val text = synonym["text"] as? String ?: continue@entry
                    val normalized = synonym["normalized"] as? String ?: continue@entry
                    synonyms.add(Synonym(text, normalized))
                }
                words.add(Words(wordTitle, path, synonyms))
            }
            if (!ids.add(id)) continue
            valid.add(Entry(id, title, detail, feature, enabled, bonus, words))
        }
        this.entries = valid
    }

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

        private fun normalizeQuery(text: String): String {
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

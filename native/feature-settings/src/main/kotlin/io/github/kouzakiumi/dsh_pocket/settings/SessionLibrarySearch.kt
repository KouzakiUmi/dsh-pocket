package io.github.kouzakiumi.dsh_pocket.settings

/** Match Dart's UTF-16 offsets, including supplementary cased letters and full-width IME input. */
internal fun foldLibraryText(text: String): String = buildString(text.length) {
    var i = 0
    while (i < text.length) {
        val code = text.codePointAt(i)
        val width = Character.charCount(code)
        when {
            code == 0x3000 -> append(' ')
            code in 0xff01..0xff5e -> append((code - 0xfee0).toChar().lowercaseChar())
            code < 128 -> append(code.toChar().lowercaseChar())
            else -> {
                val original = text.substring(i, i + width)
                append(original.lowercase().takeIf { it.length == width } ?: original)
            }
        }
        i += width
    }
}

private val spaces = Regex("[\\s\\p{Z}]+")
internal fun libraryTerms(query: String) =
    foldLibraryText(query).split(spaces).filter { it.isNotEmpty() }.distinct()

// The Host's FTS treats repeated words and full-width forms as distinct phrases.
internal fun sameLibraryQuery(a: String, b: String) =
    a.trim().lowercase().replace(spaces, " ") == b.trim().lowercase().replace(spaces, " ")

internal fun libraryFolder(cwd: String?): String? {
    if (cwd.isNullOrEmpty()) return null
    val path = cwd.trimEnd('/', '\\')
    return if (path.isEmpty()) "/" else path.substringAfterLast('/').substringAfterLast('\\')
}

internal data class LibraryExcerpt(val text: String, val matches: List<IntRange>)

/** A title or snippet with overlapping hits merged. Trim far-away context without cutting a surrogate pair. */
internal fun libraryExcerpt(text: String, terms: List<String>): LibraryExcerpt {
    if (text.isEmpty() || terms.isEmpty()) return LibraryExcerpt(text, emptyList())
    val folded = foldLibraryText(text)
    val hits = mutableListOf<IntRange>()
    for (term in terms) {
        if (term.isEmpty()) continue
        var start = folded.indexOf(term)
        while (start >= 0) {
            hits += start until start + term.length
            start = folded.indexOf(term, start + term.length)
        }
    }
    val merged = mutableListOf<IntRange>()
    for (hit in hits.sortedBy { it.first }) {
        val last = merged.lastOrNull()
        if (last == null || hit.first > last.last + 1) merged += hit
        else merged[merged.lastIndex] = last.first..maxOf(last.last, hit.last)
    }
    val first = merged.firstOrNull()?.first ?: 0
    if (first <= 15) return LibraryExcerpt(text, merged)
    var cut = first - 14
    if (text[cut].isLowSurrogate()) cut--
    val space = text.indexOf(' ', cut)
    if (space in cut..cut + 8 && space < first - 1) cut = space + 1
    return LibraryExcerpt("…" + text.substring(cut), merged.map { (it.first - cut + 1)..(it.last - cut + 1) })
}

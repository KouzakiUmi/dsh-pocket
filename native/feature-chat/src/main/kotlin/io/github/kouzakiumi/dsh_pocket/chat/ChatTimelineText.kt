package io.github.kouzakiumi.dsh_pocket.chat

/** Text as presented in a sent bubble. The protocol item is always retained for copy and edit. */
internal class ChatBubbleText(val quote: String?, val body: String)

private val quotePrefix = Regex("^ {0,3}> ?")

/** Match composer_quote.dart. Leave oversized records with the lazy reader intact. */
internal fun chatBubbleText(text: String): ChatBubbleText {
    if (!quotePrefix.containsMatchIn(text) || needsMessageReader(text)) return ChatBubbleText(null, text)
    val lines = text.lines()
    val count = lines.indexOfFirst { !quotePrefix.containsMatchIn(it) }.let { if (it < 0) lines.size else it }
    val quote = lines.take(count).joinToString("\n") { it.replaceFirst(quotePrefix, "") }.trim()
    if (quote.isEmpty()) return ChatBubbleText(null, text)
    val body = lines.drop(count).dropWhile(String::isBlank).joinToString("\n").trimEnd()
    return ChatBubbleText(quote, body)
}

// Display-only masks for the recognizable formats in diagnostics/secret_mask.dart.
// Use literal prefixes and bounded lookahead. No caller stores these display strings as drafts.
private val chatCredential = Regex(
    """sk-(?=[A-Za-z0-9_-]{0,255}[0-9])[A-Za-z0-9_-]{20,}|AIza[A-Za-z0-9_-]{35}|""" +
        """gh[opusr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{22,}|glpat-[A-Za-z0-9_-]{20,}|""" +
        """npm_[A-Za-z0-9]{36,}|hf_[A-Za-z0-9]{30,}|(?:AKIA|ASIA)[A-Z0-9]{16}\b|""" +
        """LTAI[A-Za-z0-9]{12,20}\b|AKID[A-Za-z0-9]{28,36}\b|xox[abprs]-[A-Za-z0-9-]{10,}|""" +
        """[sr]k_(?:live|test)_[A-Za-z0-9]{16,}|whsec_[A-Za-z0-9]{24,}|""" +
        """eyJ[A-Za-z0-9_-]{8,2048}\.eyJ[A-Za-z0-9_-]{8,2048}\.[A-Za-z0-9_-]{8,}""",
)
private val chatAddress = Regex("""://([^\s/:@?#]+):[^\s/@?#]+@""")
private val chatKeyBlock = Regex("""(?s)-----BEGIN [A-Z0-9 ]{0,40}PRIVATE KEY-----.*?(?:-----END [A-Z0-9 ]{0,40}PRIVATE KEY-----|\z)""")

internal fun chatMaskedText(text: String): String {
    val keys = if ("-----BEGIN " in text) chatKeyBlock.replace(text, "••••••••") else text
    val urls = if ("://" in keys) chatAddress.replace(keys) { "://" + it.groupValues[1] + ":••••••••@" } else keys
    return chatCredential.replace(urls) { it.value.take(8) + "••••••••" }
}

private val quoteMark = Regex("""(?m)^ {0,3}(?:#{1,6}|>+|[-*+]|\d+[.)])\s+""")
private val quoteEmphasis = Regex("""\*\*|__|\x60+|~~""")
private val quoteWhitespace = Regex("""\s+""")

/** As in message_selection.dart the handles may cut a credential in half.
 * Match against the full message, even if the selection looks harmless. */
internal fun speakableSelection(selected: String, message: String): String {
    val words = selected.trim()
    if (words.isEmpty()) return ""
    var cut: BooleanArray? = null
    fun omit(start: Int, end: Int) {
        val mask = cut ?: BooleanArray(selected.length).also { cut = it }
        mask.fill(true, start, end)
    }
    val credentials = chatCredential.findAll(message).map { it.value } +
        chatAddress.findAll(message).map { it.value.substring(it.groupValues[1].length + 4).dropLast(1) } +
        chatKeyBlock.findAll(message).map { it.value }
    for (secret in credentials) {
        if (words.length >= 4 && secret.contains(words)) return ""
        var from = 0
        while (true) {
            val at = selected.indexOf(secret, from)
            if (at < 0) break
            omit(at, at + secret.length)
            from = at + 1
        }
        val size = minOf(secret.length, selected.length)
        for (n in size downTo 4) {
            if (selected.regionMatches(0, secret, secret.length - n, n)) {
                omit(0, n)
                break
            }
        }
        for (n in size downTo 4) {
            if (selected.regionMatches(selected.length - n, secret, 0, n)) {
                omit(selected.length - n, selected.length)
                break
            }
        }
    }
    val mask = cut ?: return selected
    return selected.filterIndexed { index, _ -> !mask[index] }
}

/** Avoid measuring an entire multi-megabyte reply to display a one- or two-line preview. */
internal fun chatQuotePreview(text: String): String {
    val prefix = if (text.length > 4096) text.substring(0, if (text[4095].isHighSurrogate()) 4095 else 4096) else text
    return chatMaskedText(prefix).replace(quoteMark, "").replace(quoteEmphasis, "").replace(quoteWhitespace, " ").trim()
}

/** The live thinking ticker only lays out its last 2,000 UTF-16 units. */
internal fun chatThinkingTail(text: String): String {
    val start = (text.length - 2_000).coerceAtLeast(0)
    val tail = text.substring(if (start > 0 && text[start].isLowSurrogate()) start + 1 else start)
    return tail.replace("**", "").lineSequence().filterNot(String::isBlank).joinToString("\n").trim()
}

fun withChatQuote(quote: String?, draft: String): String {
    val body = draft.trim()
    val passage = quote?.replace("\r\n", "\n")?.replace('\r', '\n')
        ?.replace(Regex("[ \\t]+\n"), "\n")?.replace(Regex("\n{3,}"), "\n\n")?.trim().orEmpty()
    if (passage.isEmpty()) return body
    val clipped = if (passage.codePointCount(0, passage.length) > 1200)
        passage.substring(0, passage.offsetByCodePoints(0, 1200)).trimEnd() + "…" else passage
    val block = clipped.lines().joinToString("\n") { if (it.isEmpty()) ">" else "> $it" }
    return if (body.isEmpty()) block else "$block\n\n$body"
}

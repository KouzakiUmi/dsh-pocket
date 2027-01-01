package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.lang.Character.UnicodeScript
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal data class TranslationLimits(val provider: String, val target: String, val max: Int)
internal data class ReasoningFragment(val text: String, val suffix: String, val complete: Boolean)
private const val limitsEndpoint = "cotTranslation/limits"
private const val translateEndpoint = "cotTranslation/translate"

internal class TranslationEndpointAbsent : Exception()

private fun DshException.isAbsent(endpoint: String, kind: String): Boolean = when (this) {
    is DshHttpException -> statusCode == 404
    is DshCarrierRefusedException -> code in setOf("unavailable", "unsupported", "METHOD_NOT_ALLOWED")
    is DshRemoteException -> {
        val matches = details?.get("endpoint") == JsonPrimitive(endpoint)
        when (code) {
            "gateway/invocation-unavailable" -> matches
            "gateway/lookup-not-found" -> details.isNullOrEmpty() || matches
            "METHOD_NOT_ALLOWED" -> kind == "remote-relay" && matches && details?.get("remote") == JsonPrimitive(true)
            else -> false
        }
    }
    else -> false
}

/** Bound to a live session and the host's accepted provider. Reading limits never sends text. */
class ReasoningTranslator(
    private val carrier: DshCarrier, private val id: String, private val language: String,
    private val current: () -> Boolean, internal val settings: () -> Unit,
) {
    private suspend fun request(name: String, args: JsonObject = buildJsonObject {}) : JsonElement? {
        if (!current()) throw CancellationException()
        // Capabilities may change during a retry delay or before the next paragraph.
        if (!carrier.allowsEndpoint(limitsEndpoint) || !carrier.allowsEndpoint(translateEndpoint)) {
            throw TranslationEndpointAbsent()
        }
        try {
            val reply = carrier.call(name, args)
            if (!current()) throw CancellationException()
            return when (reply) {
                is DshRpcResult.Ok -> reply.value
                is DshRpcResult.Error -> throw reply.error
            }
        } catch (error: DshException) {
            if (!current()) throw CancellationException()
            if (error.isAbsent(name, carrier.kind)) throw TranslationEndpointAbsent()
            throw error
        }
    }

    internal suspend fun limits(): TranslationLimits? {
        // Only retry the content-free probe. A missing export must bypass startup retries.
        val doc = try {
            readWhenReady(current) { request(limitsEndpoint) } as? JsonObject ?: return null
        } catch (_: TranslationEndpointAbsent) {
            return null
        } catch (error: DshException) {
            if (!current()) throw CancellationException()
            // An inconclusive startup probe can be repeated on the next expansion.
            when (error) {
                is DshTransportException, is DshProtocolException, is DshCarrierLostException -> return null
                is DshHttpException -> if (error.statusCode in 502..504) return null
                else -> Unit
            }
            throw error
        }
        val accepted = doc["preferences"] as? JsonObject
        fun field(name: String) = (accepted?.get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content
        val provider = field("provider") ?: "bing"
        val enabled = doc["availableProviders"] as? JsonArray
        if (!enabled.isNullOrEmpty() && JsonPrimitive(provider) !in enabled) return null
        val max = (doc["maxTextChars"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: 4000
        return TranslationLimits(provider, field("targetLanguage")?.takeUnless { it == "auto" }
            ?: language.substringBefore('-').substringBefore('_'), max)
    }

    internal suspend fun translate(limits: TranslationLimits, text: String): String {
        require(text.length <= limits.max)
        val result = request(translateEndpoint, buildJsonObject {
            putJsonObject("request") {
                put("text", text)
                put("provider", limits.provider)
                put("targetLanguage", limits.target)
                put("sessionId", id)
            }
        })
        return (result as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("Missing translation")
    }
}

private val paragraphBreak = Regex("""\r?\n(?:[\t ]*\r?\n)++""")

internal fun reasoningFragments(text: String, running: Boolean, limit: Int): List<ReasoningFragment> = buildList {
    require(limit > 0)
    var start = 0
    fun paragraph(end: Int, separator: String, complete: Boolean) {
        while (end - start > limit) {
            var cut = start + limit
            if (text[cut - 1].isHighSurrogate() && text[cut].isLowSurrogate()) cut--
            if (cut == start) {
                // A host advertising a single UTF-16 unit cannot accept this scalar.
                add(ReasoningFragment(text.substring(start, start + 2), "", false))
                start += 2
                continue
            }
            var word = cut
            while (word > start && !text[word - 1].isWhitespace()) word--
            if (word > start) {
                while (word > start && text[word - 1].isWhitespace()) word--
                if (word > start) cut = word
            }
            var next = cut
            while (next < end && text[next].isWhitespace()) next++
            add(ReasoningFragment(text.substring(start, cut), text.substring(cut, next), true))
            start = next
        }
        add(ReasoningFragment(text.substring(start, end), separator, complete))
        start = end + separator.length
    }
    for (match in paragraphBreak.findAll(text)) paragraph(match.range.first, match.value, true)
    paragraph(text.length, "", !running)
}

private val fence = Regex("""^ {0,3}([`]{3,}|~{3,})""")
private val codeSpan = Regex("""([`]+).*?\1""")
private val displayMath = Regex("""(?<!\\)(?:\$\$.*?(?<!\\)\$\$|\\\[.*?(?<!\\)\\\])""", RegexOption.DOT_MATCHES_ALL)
private val phrase = Regex("""\p{IsLatin}[ \t]+\p{IsLatin}{2}""")

private class Scripts(text: String, val target: String) {
    var han = 0
    var latin = 0
    var native = 0
    var foreign = false
    init {
        var previous = UnicodeScript.UNKNOWN
        var offset = 0
        while (offset < text.length) {
            val char = text.codePointAt(offset)
            val script = UnicodeScript.of(char)
            when (script) {
                UnicodeScript.HAN -> han++
                UnicodeScript.LATIN -> if (previous != script) latin++
                UnicodeScript.COMMON -> Unit
                UnicodeScript.GREEK -> if (previous == script) foreign = true
                else -> if (Character.isLetter(char)) {
                    val own = when (script) {
                        UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA -> "ja"
                        UnicodeScript.HANGUL -> "ko"
                        UnicodeScript.CYRILLIC -> "ru"
                        else -> null
                    }
                    if (target == own) native++ else foreign = true
                }
            }
            previous = script
            offset += Character.charCount(char)
        }
    }
}

internal fun reasoningNeedsTranslation(text: String, target: String): Boolean {
    val lang = target.substringBefore('-').substringBefore('_').lowercase()
    val counts = Scripts(text, lang)
    with(counts) {
        if (foreign) return true
        if (lang in listOf("ja", "ko", "ru") && native == 0) return han + latin > 0
        when (lang) {
            "ja" -> return latin > native + han
            "ko" -> return han + latin > native
            "ru" -> return han > 0 || latin > native
            "zh" -> if (latin > han) return true else if (latin < 2) return false
            else -> return han > latin
        }
    }
    var block: String? = null
    val prose = text.lineSequence().mapNotNull { line ->
        val marker = fence.find(line)
        if (marker != null) {
            val run = marker.groupValues[1]
            if (block == null) block = run
            else if (run.startsWith(checkNotNull(block)) && line.substring(marker.range.last + 1).isBlank()) block = null
            null
        } else if (block != null) null else line.replace(codeSpan, " ")
    }.joinToString("\n")
    return prose.replace(displayMath, "\n").lineSequence().any { line ->
        phrase.containsMatchIn(line) && Scripts(line, lang).run { latin > han }
    }
}

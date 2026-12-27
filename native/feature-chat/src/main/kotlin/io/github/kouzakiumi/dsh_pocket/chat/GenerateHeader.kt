package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** Read the v1 generation grammar shared with dsh-media. Ordinary or malformed text stays verbatim. */
data class GenerateHeader(
    val video: Boolean, val ratio: String?, val amount: Int?, val detail: String?,
    val label: String?, val service: String?, val model: String?,
) {
    fun summary(s: L10n) = generationSummary(s, video, ratio, amount, detail)

    companion object {
        private const val NUMBER = """[+-]?\d+(?:\.\d+)?"""
        private val ratioShape = Regex("$NUMBER:$NUMBER")
        private val aspect = Regex("""[1-9]\d?:[1-9]\d?""")
        private val amountShape = Regex("""$NUMBER[\s\p{Z}\uFEFF]*[张秒]""")
        private val seconds = Regex("""[1-9]\d? 秒""")
        private val count = Regex("[1-4] 张")
        private val quality = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,31}")
        private val resolutionShape = Regex("$NUMBER[pPkK]")
        private val resolution = Regex("""[1-9]\d{2,3}p""")
        private val tag = Regex("""([^〈〉]+)(?:〈([a-z][a-z0-9_]{0,31})/([A-Za-z0-9][A-Za-z0-9_.:/-]{0,159})〉)?""")
        private val reserved = Regex("""\d+(?::\d+|[\s\p{Z}\uFEFF]*[张秒pPkK])""")

        private fun space(c: Char) = c == '\uFEFF' || c in '\t'..'\r' || Character.isSpaceChar(c)
        private fun trimmed(value: String) = value.isNotEmpty() && !space(value.first()) && !space(value.last())
        private fun bounded(value: String, bytes: Int) = value.length <= bytes &&
            try { value.encodeToByteArray(throwOnInvalidSequence = true).size <= bytes }
            catch (_: java.nio.charset.CharacterCodingException) { false }

        fun validLabel(value: String) = trimmed(value) && bounded(value, 160) &&
            value.none { it.isISOControl() || it in "〔〕·〈〉" } && !reserved.matches(value) &&
            !value.startsWith("质量=") && !ratioShape.matches(value) &&
            !amountShape.matches(value) && !resolutionShape.matches(value)

        fun parse(text: String): Pair<GenerateHeader, String>? {
            if (!text.startsWith("〔生成") || text.length > 1024 + 2 + 4096) return null
            val split = text.indexOf('\n')
            if (split !in 1..1025) return null
            val header = line(text.substring(0, split).removeSuffix("\r")) ?: return null
            val body = text.substring(split + 1)
            if (body.all(::space) || !bounded(body, 4096)) return null
            return header to body
        }

        private fun line(text: String): GenerateHeader? {
            if (!text.startsWith("〔生成") || !text.endsWith('〕') || !bounded(text, 1024)) return null
            val fields = text.substring(1, text.lastIndex).split(" · ")
            val video = when (fields.first()) {
                "生成视频" -> true
                "生成图像" -> false
                else -> return null
            }
            if (fields.size > 5) return null
            var rank = 0
            var ratio: String? = null
            var amount: Int? = null
            var detail: String? = null
            var model: MatchResult? = null
            for (token in fields.drop(1)) {
                if (!trimmed(token)) return null
                val next = when {
                    ratioShape.matches(token) -> {
                        if (!aspect.matches(token)) return null
                        ratio = token
                        1
                    }
                    amountShape.matches(token) -> {
                        if (!(if (video) seconds else count).matches(token)) return null
                        amount = token.substringBefore(' ').toInt()
                        if (amount > 60) return null
                        2
                    }
                    token.startsWith("质量=") -> {
                        detail = token.removePrefix("质量=")
                        if (video || !quality.matches(detail)) return null
                        3
                    }
                    resolutionShape.matches(token) -> {
                        if (!video || !resolution.matches(token)) return null
                        detail = token
                        3
                    }
                    else -> {
                        model = tag.matchEntire(token) ?: return null
                        if (!validLabel(model.groupValues[1])) return null
                        4
                    }
                }
                if (next <= rank) return null
                rank = next
            }
            return GenerateHeader(video, ratio, amount, detail, model?.groups?.get(1)?.value,
                model?.groups?.get(2)?.value, model?.groups?.get(3)?.value)
        }

        internal fun splitTitle(title: String): Pair<Boolean, String>? {
            val video = when {
                title.startsWith("〔生成视频") -> true
                title.startsWith("〔生成图像") -> false
                else -> return null
            }
            val after = title.drop("〔生成图像".length)
            val end = title.indexOf('〕')
            if (after.isEmpty() || after == " ·" || (after.startsWith(" · ") && end < 0)) return video to ""
            if (end !in 1..1023 || line(title.substring(0, end + 1)) == null) return null
            val rest = title.substring(end + 1)
            if (rest.isNotEmpty() && !rest.startsWith(' ')) return null
            return video to rest.removePrefix(" ")
        }
    }
}

fun generationSummary(s: L10n, video: Boolean, ratio: String?, amount: Int?, detail: String?) =
    if (video) listOfNotNull(s.mediaKindVideo, amount?.let { s.mediaSeconds(it.toLong()) }, detail).joinToString(" · ")
    else listOfNotNull(s.mediaKindImage, ratio, amount?.let { s.mediaCount(it.toLong()) }).joinToString(" · ")

fun chatTitleShown(title: String, s: L10n): String {
    val (video, rest) = GenerateHeader.splitTitle(title) ?: return title
    return rest.ifEmpty { if (video) s.mediaTitleVideo else s.mediaTitleImage }
}

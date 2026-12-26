package io.github.kouzakiumi.dsh_pocket.nativeui

/**
 * Counts Unicode extended grapheme clusters (UAX #29 core rules) without
 * requiring Android APIs so JVM unit tests share the same contract.
 * On Android (`minSdk >= 24`), [NativeReplyPrefsPanel] supplies ICU's
 * `android.icu.text.BreakIterator.getCharacterInstance(Locale.ROOT)`.
 */
internal fun countExtendedGraphemes(text: CharSequence): Int {
    val len = text.length
    if (len == 0) return 0
    var count = 0
    var i = 0
    var prevKind = GraphemeKind.OTHER
    var prevBasePicto = false
    var riCount = 0
    while (i < len) {
        val cp = Character.codePointAt(text, i)
        val step = Character.charCount(cp)
        val kind = classifyGrapheme(cp)
        val shouldBreak = if (i == 0) {
            true
        } else {
            when {
                prevKind == GraphemeKind.CR && kind == GraphemeKind.LF -> false
                prevKind == GraphemeKind.CONTROL || prevKind == GraphemeKind.CR || prevKind == GraphemeKind.LF -> true
                kind == GraphemeKind.CONTROL || kind == GraphemeKind.CR || kind == GraphemeKind.LF -> true
                isHangulNoBreak(prevKind, kind) -> false
                kind == GraphemeKind.EXTEND || kind == GraphemeKind.ZWJ || kind == GraphemeKind.SPACING_MARK -> false
                prevKind == GraphemeKind.PREPEND -> false
                prevKind == GraphemeKind.ZWJ && prevBasePicto && kind == GraphemeKind.EXT_PICTO -> false
                prevKind == GraphemeKind.REGIONAL_INDICATOR && kind == GraphemeKind.REGIONAL_INDICATOR && riCount % 2 == 1 -> false
                else -> true
            }
        }
        if (shouldBreak) {
            count++
            riCount = if (kind == GraphemeKind.REGIONAL_INDICATOR) 1 else 0
            prevBasePicto = kind == GraphemeKind.EXT_PICTO
        } else {
            if (kind == GraphemeKind.REGIONAL_INDICATOR) riCount++
            if (kind == GraphemeKind.EXT_PICTO) prevBasePicto = true
            else if (kind != GraphemeKind.EXTEND && kind != GraphemeKind.ZWJ) prevBasePicto = false
        }
        prevKind = kind
        i += step
    }
    return count
}

private enum class GraphemeKind {
    CR,
    LF,
    CONTROL,
    PREPEND,
    EXTEND,
    ZWJ,
    SPACING_MARK,
    REGIONAL_INDICATOR,
    EXT_PICTO,
    HANGUL_L,
    HANGUL_V,
    HANGUL_T,
    HANGUL_LV,
    HANGUL_LVT,
    OTHER,
}

private fun isHangulNoBreak(prev: GraphemeKind, next: GraphemeKind): Boolean = when (prev) {
    GraphemeKind.HANGUL_L -> next == GraphemeKind.HANGUL_L || next == GraphemeKind.HANGUL_V ||
        next == GraphemeKind.HANGUL_LV || next == GraphemeKind.HANGUL_LVT
    GraphemeKind.HANGUL_LV, GraphemeKind.HANGUL_V -> next == GraphemeKind.HANGUL_V || next == GraphemeKind.HANGUL_T
    GraphemeKind.HANGUL_LVT, GraphemeKind.HANGUL_T -> next == GraphemeKind.HANGUL_T
    else -> false
}

private fun classifyGrapheme(cp: Int): GraphemeKind {
    if (cp == 0x000D) return GraphemeKind.CR
    if (cp == 0x000A) return GraphemeKind.LF
    if (cp == 0x200D) return GraphemeKind.ZWJ
    if (cp == 0x200C) return GraphemeKind.EXTEND
    if (cp in 0x1F1E6..0x1F1FF) return GraphemeKind.REGIONAL_INDICATOR
    if (cp in 0x1F3FB..0x1F3FF) return GraphemeKind.EXTEND
    if (cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF || cp in 0xE0020..0xE007F) return GraphemeKind.EXTEND
    if (cp in 0x1100..0x115F || cp in 0xA960..0xA97C) return GraphemeKind.HANGUL_L
    if (cp in 0x1160..0x11A7 || cp in 0xD7B0..0xD7C6) return GraphemeKind.HANGUL_V
    if (cp in 0x11A8..0x11FF || cp in 0xD7CB..0xD7FB) return GraphemeKind.HANGUL_T
    if (cp in 0xAC00..0xD7A3) {
        return if ((cp - 0xAC00) % 28 == 0) GraphemeKind.HANGUL_LV else GraphemeKind.HANGUL_LVT
    }
    val type = Character.getType(cp)
    if (type == Character.CONTROL.toInt() || type == Character.LINE_SEPARATOR.toInt() ||
        type == Character.PARAGRAPH_SEPARATOR.toInt()
    ) return GraphemeKind.CONTROL
    if (type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt()) {
        return GraphemeKind.EXTEND
    }
    if (type == Character.COMBINING_SPACING_MARK.toInt()) return GraphemeKind.SPACING_MARK
    if (type == Character.FORMAT.toInt()) return GraphemeKind.PREPEND
    if (isExtendedPictographic(cp)) return GraphemeKind.EXT_PICTO
    return GraphemeKind.OTHER
}

private fun isExtendedPictographic(cp: Int): Boolean =
    cp in 0x2600..0x27BF ||
        cp in 0x1F000..0x1FAFF ||
        cp in 0x2300..0x23FF ||
        cp == 0x00A9 || cp == 0x00AE || cp == 0x203C || cp == 0x2049 ||
        cp == 0x2122 || cp == 0x2139 || cp in 0x2194..0x21AA ||
        cp in 0x2B05..0x2B55 || cp == 0x3030 || cp == 0x303D || cp == 0x3297 || cp == 0x3299

/**
 * Validated, codec-safe payload for [NativeReplyPrefsPanel].
 *
 * File I/O and `GuestFs` ownership remain strictly in Dart; this model only
 * carries resolved copy, theme colors, limits and sequence tokens across the
 * platform-view channel.
 */
internal data class NativeReplyPrefsModel(
    val viewEpoch: Int,
    val ackEditSeq: Int,
    val ackSaveSeq: Int,
    val maxChars: Int,
    val loaded: Boolean,
    val saving: Boolean,
    val text: String,
    val savedText: String,
    val description: String,
    val hint: String,
    val saveLabel: String,
    val savingLabel: String,
    val error: String,
    val retryLabel: String,
    val fg: Int,
    val muted: Int,
    val card: Int,
    val border: Int,
    val accent: Int,
    val onAccent: Int,
    val danger: Int,
    val disabledBg: Int,
    val disabledFg: Int,
) {
    companion object {
        private const val MAX_LABEL_LENGTH = 2048
        private const val MAX_LIMIT_CHARS = 1_000_000

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        private fun parseRequiredText(map: Map<*, *>, key: String): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_LABEL_LENGTH }

        private fun parseOptionalText(map: Map<*, *>, key: String, maxLen: Int): String? {
            val value = map[key] as? String ?: return null
            return value.takeIf { it.length <= maxLen }
        }

        fun parse(value: Any?): NativeReplyPrefsModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val ackEditSeq = (map["ackEditSeq"] as? Int)?.takeIf { it >= 0 } ?: return null
            val ackSaveSeq = (map["ackSaveSeq"] as? Int)?.takeIf { it >= 0 } ?: return null
            val maxChars = (map["maxChars"] as? Int)?.takeIf { it in 1..MAX_LIMIT_CHARS } ?: return null
            val loaded = map["loaded"] as? Boolean ?: return null
            val saving = map["saving"] as? Boolean ?: return null
            // Do not enforce a UTF-16 byte/unit multiplier on text or savedText:
            // complex grapheme clusters and pre-existing long files must render verbatim.
            val text = map["text"] as? String ?: return null
            val savedText = map["savedText"] as? String ?: return null
            val description = parseRequiredText(map, "description") ?: return null
            val hint = parseRequiredText(map, "hint") ?: return null
            val saveLabel = parseRequiredText(map, "saveLabel") ?: return null
            val savingLabel = parseRequiredText(map, "savingLabel") ?: return null
            val error = parseOptionalText(map, "error", MAX_LABEL_LENGTH) ?: return null
            val retryLabel = when (val raw = map["retryLabel"]) {
                null -> ""
                is String -> raw.takeIf { it.length <= MAX_LABEL_LENGTH } ?: return null
                else -> return null
            }
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val card = parseColor(map, "card") ?: return null
            val border = parseColor(map, "border") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val onAccent = parseColor(map, "onAccent") ?: return null
            val danger = parseColor(map, "danger") ?: return null
            val disabledBg = parseColor(map, "disabledBg") ?: return null
            val disabledFg = parseColor(map, "disabledFg") ?: return null
            return NativeReplyPrefsModel(
                viewEpoch = viewEpoch,
                ackEditSeq = ackEditSeq,
                ackSaveSeq = ackSaveSeq,
                maxChars = maxChars,
                loaded = loaded,
                saving = saving,
                text = text,
                savedText = savedText,
                description = description,
                hint = hint,
                saveLabel = saveLabel,
                savingLabel = savingLabel,
                error = error,
                retryLabel = retryLabel,
                fg = fg,
                muted = muted,
                card = card,
                border = border,
                accent = accent,
                onAccent = onAccent,
                danger = danger,
                disabledBg = disabledBg,
                disabledFg = disabledFg,
            )
        }
    }
}

/**
 * Pure state guard for [NativeReplyPrefsPanel].
 *
 * Ensures:
 * - Older `viewEpoch` renders cannot replace newer attempts.
 * - Stale renders (`ackEditSeq < editSeq`) cannot clobber in-flight typing.
 * - Save length limits are measured in extended grapheme clusters.
 * - Save taps are strictly single-flight until Dart acknowledges or finishes saving.
 */
internal class NativeReplyPrefsSyncState(
    private val countGraphemes: (CharSequence) -> Int = ::countExtendedGraphemes,
) {
    var activeEpoch: Int = 0
        private set

    var editSeq: Int = 0
        private set

    var saveSeq: Int = 0
        private set

    var displayedText: String = ""
        private set

    var submitting: Boolean = false
        private set

    var rendered: Boolean = false
        private set

    fun onRender(model: NativeReplyPrefsModel): Boolean {
        if (rendered && model.viewEpoch < activeEpoch) return false
        rendered = true
        activeEpoch = model.viewEpoch
        if (model.ackEditSeq >= editSeq) {
            displayedText = model.text
        }
        if (model.saving) {
            submitting = true
        } else if (model.ackSaveSeq >= saveSeq) {
            submitting = false
        }
        return true
    }

    fun onTextChanged(nextText: String, loaded: Boolean, saving: Boolean): Int? {
        if (!rendered || !loaded || saving || submitting) return null
        if (nextText == displayedText) return null
        displayedText = nextText
        return ++editSeq
    }

    fun canSave(model: NativeReplyPrefsModel): Boolean {
        if (!rendered || !model.loaded || model.saving || submitting) return false
        if (displayedText == model.savedText) return false
        return countGraphemes(displayedText) <= model.maxChars
    }

    fun onSaveTap(model: NativeReplyPrefsModel): Map<String, Any>? {
        if (!canSave(model)) return null
        submitting = true
        val seq = ++saveSeq
        return mapOf(
            "viewEpoch" to model.viewEpoch,
            "text" to displayedText,
            "editSeq" to editSeq,
            "saveSeq" to seq,
        )
    }
}

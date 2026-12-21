package io.github.kouzakiumi.dsh_pocket.nativeui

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
            // Allow reading an existing file larger than maxChars (up to 4x) without
            // trapping the editor in a render failure loop; input filter enforces maxChars.
            val text = parseOptionalText(map, "text", maxChars * 4) ?: return null
            val savedText = parseOptionalText(map, "savedText", maxChars * 4) ?: return null
            val description = parseRequiredText(map, "description") ?: return null
            val hint = parseRequiredText(map, "hint") ?: return null
            val saveLabel = parseRequiredText(map, "saveLabel") ?: return null
            val savingLabel = parseRequiredText(map, "savingLabel") ?: return null
            val error = parseOptionalText(map, "error", MAX_LABEL_LENGTH) ?: return null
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
 * - Save taps are strictly single-flight until Dart acknowledges or finishes saving.
 */
internal class NativeReplyPrefsSyncState {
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
        return displayedText.length <= model.maxChars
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

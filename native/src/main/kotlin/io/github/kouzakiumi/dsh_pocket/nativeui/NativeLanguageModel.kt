package io.github.kouzakiumi.dsh_pocket.nativeui

/**
 * Validated, codec-safe payload for [NativeLanguagePanel].
 *
 * `appLanguageProvider` and `SharedPreferences` stay owned by Dart; this model
 * carries the fixed 7 language options, current selection, theme colors and
 * attempt epoch across the platform-view channel.
 */
internal data class NativeLanguageOption(
    val id: String,
    val label: String,
)

internal data class NativeLanguageModel(
    val viewEpoch: Int,
    val selectedId: String,
    val options: List<NativeLanguageOption>,
    val fg: Int,
    val muted: Int,
    val card: Int,
    val accent: Int,
    val selection: Int,
    val divider: Int,
) {
    companion object {
        val EXPECTED_IDS = listOf("system", "zh", "en", "ja", "ru", "es", "ko")
        private val EXPECTED_ID_SET = EXPECTED_IDS.toSet()
        private const val MAX_LABEL_LENGTH = 256

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        fun parse(value: Any?): NativeLanguageModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val selectedId = (map["selectedId"] as? String)?.takeIf { it in EXPECTED_ID_SET } ?: return null
            val rawOptions = map["options"] as? List<*> ?: return null
            if (rawOptions.size != EXPECTED_IDS.size) return null
            val options = ArrayList<NativeLanguageOption>(EXPECTED_IDS.size)
            val seen = HashSet<String>(EXPECTED_IDS.size)
            for (raw in rawOptions) {
                val item = raw as? Map<*, *> ?: return null
                val id = (item["id"] as? String)?.takeIf { it in EXPECTED_ID_SET } ?: return null
                val label = (item["label"] as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_LABEL_LENGTH }
                    ?: return null
                if (!seen.add(id)) return null
                options.add(NativeLanguageOption(id, label))
            }
            if (seen != EXPECTED_ID_SET) return null
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val card = parseColor(map, "card") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val selection = parseColor(map, "selection") ?: return null
            val divider = parseColor(map, "divider") ?: return null
            return NativeLanguageModel(
                viewEpoch = viewEpoch,
                selectedId = selectedId,
                options = options,
                fg = fg,
                muted = muted,
                card = card,
                accent = accent,
                selection = selection,
                divider = divider,
            )
        }
    }
}

/**
 * Pure state guard for [NativeLanguagePanel].
 *
 * Rejects stale `viewEpoch` renders and guarantees rapid or repeated taps emit
 * at most one selection event for a given sheet attempt.
 */
internal class NativeLanguageSyncState {
    var activeEpoch: Int = 0
        private set

    var selectedId: String = ""
        private set

    var submitted: Boolean = false
        private set

    var rendered: Boolean = false
        private set

    fun onRender(model: NativeLanguageModel): Boolean {
        if (rendered && model.viewEpoch < activeEpoch) return false
        if (model.viewEpoch > activeEpoch) {
            submitted = false
        }
        rendered = true
        activeEpoch = model.viewEpoch
        if (!submitted) {
            selectedId = model.selectedId
        }
        return true
    }

    fun onSelectTap(optionId: String): Map<String, Any>? {
        if (!rendered || submitted) return null
        if (optionId !in NativeLanguageModel.EXPECTED_IDS) return null
        submitted = true
        selectedId = optionId
        return mapOf(
            "viewEpoch" to activeEpoch,
            "language" to optionId,
        )
    }
}

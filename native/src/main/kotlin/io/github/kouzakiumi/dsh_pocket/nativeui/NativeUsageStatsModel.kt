package io.github.kouzakiumi.dsh_pocket.nativeui

/**
 * Validated, codec-safe payload for [NativeUsageStatsPanel].
 *
 * State persistence and `usageStatsProvider` ownership remain in Dart; this
 * model only carries resolved copy, theme colors, current flags and sequence
 * tokens across the platform-view channel.
 */
internal data class NativeUsageStatsModel(
    val viewEpoch: Int,
    val ackSeq: Int,
    val enabled: Boolean,
    val interactive: Boolean,
    val reducedMotion: Boolean,
    val sectionTitle: String,
    val switchTitle: String,
    val footer: String,
    val target: String?,
    val fg: Int,
    val muted: Int,
    val card: Int,
    val accent: Int,
    val selection: Int,
    val track: Int,
) {
    companion object {
        const val TARGET_ID = "usage-stats"
        private const val MAX_TEXT_LENGTH = 2048

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        private fun parseText(map: Map<*, *>, key: String): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_TEXT_LENGTH }

        fun parse(value: Any?): NativeUsageStatsModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val ackSeq = (map["ackSeq"] as? Int)?.takeIf { it >= 0 } ?: return null
            val enabled = map["enabled"] as? Boolean ?: return null
            val interactive = map["interactive"] as? Boolean ?: return null
            val reducedMotion = map["reducedMotion"] as? Boolean ?: false
            val sectionTitle = parseText(map, "sectionTitle") ?: return null
            val switchTitle = parseText(map, "switchTitle") ?: return null
            val footer = parseText(map, "footer") ?: return null
            val targetRaw = map["target"]
            val target = when (targetRaw) {
                null -> null
                is String -> targetRaw.takeIf { it.length <= 128 }
                else -> return null
            }
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val card = parseColor(map, "card") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val selection = parseColor(map, "selection") ?: return null
            val track = parseColor(map, "track") ?: return null
            return NativeUsageStatsModel(
                viewEpoch = viewEpoch,
                ackSeq = ackSeq,
                enabled = enabled,
                interactive = interactive,
                reducedMotion = reducedMotion,
                sectionTitle = sectionTitle,
                switchTitle = switchTitle,
                footer = footer,
                target = target,
                fg = fg,
                muted = muted,
                card = card,
                accent = accent,
                selection = selection,
                track = track,
            )
        }
    }
}

/**
 * Coordinates optimistic local toggle state, visibility-gated notice delivery
 * and single-shot search-target highlighting without taking over persistence.
 */
internal class NativeUsageStatsSyncState {
    var actionSeq: Int = 0
        private set

    var displayedEnabled: Boolean = false
        private set

    var rendered: Boolean = false
        private set

    private var notifiedEpoch: Int? = null
    private var revealed: Boolean = false

    fun onRender(model: NativeUsageStatsModel): Boolean {
        rendered = true
        // Only overwrite the displayed switch state once Dart has acknowledged
        // at least our latest local tap, preventing stale renders from causing
        // flicker or dropped intent during rapid repeated toggles.
        if (model.ackSeq >= actionSeq) {
            displayedEnabled = model.enabled
        }
        return displayedEnabled
    }

    fun onTap(interactive: Boolean): Pair<Int, Boolean>? {
        if (!rendered || !interactive) return null
        val seq = ++actionSeq
        val next = !displayedEnabled
        displayedEnabled = next
        return seq to next
    }

    fun shouldEmitVisible(viewEpoch: Int?, isVisible: Boolean): Boolean {
        if (!rendered || !isVisible || viewEpoch == null || viewEpoch < 1) return false
        if (notifiedEpoch == viewEpoch) return false
        notifiedEpoch = viewEpoch
        return true
    }

    fun shouldHighlightTarget(target: String?, isVisible: Boolean): Boolean {
        if (!rendered || revealed || !isVisible || target != NativeUsageStatsModel.TARGET_ID) return false
        revealed = true
        return true
    }
}

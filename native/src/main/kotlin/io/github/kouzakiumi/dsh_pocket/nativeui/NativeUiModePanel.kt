package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface

internal data class NativeUiModeRow(
    val id: String,
    val title: String,
    val detail: String,
)

internal data class NativeUiModeModel(
    val viewEpoch: Int,
    val revision: Int,
    val loaded: Boolean,
    val selected: String,
    val rows: List<NativeUiModeRow>,
    val fg: Int,
    val muted: Int,
    val accent: Int,
    val divider: Int,
) {
    companion object {
        val EXPECTED_IDS = listOf("native", "web")
        private val EXPECTED_ID_SET = EXPECTED_IDS.toSet()
        private const val MAX_TITLE_LENGTH = 256
        private const val MAX_DETAIL_LENGTH = 512

        private fun parseColor(map: Map<*, *>, key: String): Int? = when (val value = map[key]) {
            is Int -> value
            is Long -> value.takeIf { it in 0..0xffffffffL }?.toInt()
            else -> null
        }

        private fun parseRequiredText(map: Map<*, *>, key: String, maxLen: Int): String? =
            (map[key] as? String)?.takeIf { it.isNotBlank() && it.length <= maxLen }

        private fun parseOptionalText(map: Map<*, *>, key: String, maxLen: Int): String? =
            (map[key] as? String)?.takeIf { it.length <= maxLen }

        fun parse(value: Any?): NativeUiModeModel? {
            val map = value as? Map<*, *> ?: return null
            val viewEpoch = (map["viewEpoch"] as? Int)?.takeIf { it >= 1 } ?: return null
            val revision = (map["revision"] as? Int)?.takeIf { it >= 0 } ?: return null
            val loaded = map["loaded"] as? Boolean ?: return null
            val selected = (map["selected"] as? String)?.takeIf { it in EXPECTED_ID_SET } ?: return null
            val rawRows = map["rows"] as? List<*> ?: return null
            if (rawRows.size != EXPECTED_IDS.size) return null
            val rows = ArrayList<NativeUiModeRow>(EXPECTED_IDS.size)
            for ((index, raw) in rawRows.withIndex()) {
                val item = raw as? Map<*, *> ?: return null
                val id = (item["id"] as? String)?.takeIf { it == EXPECTED_IDS[index] } ?: return null
                val title = parseRequiredText(item, "title", MAX_TITLE_LENGTH) ?: return null
                val detail = parseOptionalText(item, "detail", MAX_DETAIL_LENGTH) ?: return null
                rows.add(NativeUiModeRow(id = id, title = title, detail = detail))
            }
            val fg = parseColor(map, "fg") ?: return null
            val muted = parseColor(map, "muted") ?: return null
            val accent = parseColor(map, "accent") ?: return null
            val divider = parseColor(map, "divider") ?: return null
            return NativeUiModeModel(
                viewEpoch = viewEpoch,
                revision = revision,
                loaded = loaded,
                selected = selected,
                rows = rows,
                fg = fg,
                muted = muted,
                accent = accent,
                divider = divider,
            )
        }
    }
}

/**
 * Android-native home UI mode selector (`dsh/native/ui_mode`).
 *
 * Renders transparently at natural content height inside Flutter's
 * `SettingsSection`. Reuses [SettingsIndicator] for theme-independent radio
 * geometry, disables rows until `loaded=true`, ignores tapping the active
 * option, locks for confirmation after the first valid switch per epoch, and
 * invalidates detached rows whenever `viewEpoch` advances.
 */
class NativeUiModePanel(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
    onHeightChanged: (Double) -> Unit,
) : NativeSettingsRadioList(context, NativeUiModeModel.EXPECTED_IDS, onHeightChanged) {
    private var model: NativeUiModeModel? = null
    private var pending: String? = null

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeUiModeModel.parse(data)
            ?: throw IllegalArgumentException("Invalid UI mode model")
        val previous = model
        if (previous == null || next.viewEpoch > previous.viewEpoch) {
            pending = null
            rebuildRows(::handleSelect)
        } else {
            if (next.viewEpoch < previous.viewEpoch || next.revision < previous.revision) return
            if (pending != null && next.revision == previous.revision) return
            pending = null
        }
        model = next
        setDividerColor(next.divider)
        next.rows.forEachIndexed { index, item ->
            rows[index].bind(item.title, item.detail, next.fg, next.muted, font)
        }
        updateSelection(next)
    }

    private fun updateSelection(current: NativeUiModeModel) {
        val interactive = current.loaded && pending == null
        for (row in rows) {
            val selected = row.optionId == (pending ?: current.selected)
            row.updateSelection(selected, if (selected) current.accent else current.muted, interactive)
            row.alpha = if (!current.loaded || (!interactive && !selected)) 0.5f else 1f
        }
    }

    private fun handleSelect(id: String) {
        val current = model ?: return
        if (disposed || !current.loaded || pending != null || id == current.selected) return
        pending = id
        updateSelection(current)
        action("select", mapOf("viewEpoch" to current.viewEpoch, "seq" to current.revision + 1, "id" to id))
    }
}

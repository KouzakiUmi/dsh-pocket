package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.JsonArray

/** ui_config_labels.dart — use the human-readable value, not the raw action or its payload. */
fun HostUiEntry.settingLabel(s: L10n): Pair<String, String> {
    val fields = (value as? JsonArray).orEmpty()
    val count = fields.size.toLong()
    if (key.startsWith("hide.")) return s.commonHide to when (val target = key.substringAfter('.')) {
        "turnFooter" -> s.shellHideTurnFooter
        "tokenCount" -> s.shellHideTokenCount
        "reasoningDetails" -> s.shellHideReasoning
        "activityStrip" -> s.shellHideActivityStrip
        "whaleTail" -> s.shellHideWhaleTail
        "todoPill" -> s.shellHideTodoPill
        "goalBar" -> s.shellHideGoalBar
        "pluginCapsule" -> s.plugslotsChatEntry
        else -> target
    }
    if (key.startsWith("plugins.seats|")) {
        val label = when (display) {
            "native" -> s.shellSeatNative
            "island" -> s.shellSeatIsland
            "web" -> s.shellSeatWeb
            "hidden" -> s.commonHide
            else -> display
        }
        return s.shellPlugins to (key.substringAfterLast('|') + " · " + label)
    }
    return when (key) {
        "header.actions" -> s.shellHeaderActions to if (count == 0L) s.shellAllHidden else s.shellSettingCount(count)
        "composer.quickActions" -> s.shellQuickActions to s.shellSettingCount(count)
        "emptyState.suggestions" -> s.shellSuggestionCards to s.shellSuggestionCardCount(count)
        "drawer.groups" -> s.shellDrawerGroups to if (fields.isEmpty()) s.shellAllHidden else
            fields.joinToString(s.shellListSeparator) {
                when (val group = it.uiString) {
                    "pinned" -> s.commonPin
                    "folders" -> s.shellFolders
                    "today" -> s.shellToday
                    "yesterday" -> s.commonYesterday
                    "thisWeek" -> s.shellThisWeek
                    "earlier" -> s.shellEarlier
                    else -> group.orEmpty()
                }
            }
        "drawer.sort" -> s.shellDrawerSort to if (display == "created") s.shellCreatedTime else s.shellRecentActivity
        "drawer.filter" -> s.shellDrawerFilter to when (display) {
            "running" -> s.commonRunning
            "pending" -> s.shellPending
            "unread" -> s.shellUnread
            else -> s.shellAll
        }
        "density" -> s.shellDensity to if (display == "compact") s.shellCompact else s.shellSpacious
        "theme.mode" -> s.shellThemeMode to when (display) {
            "light" -> s.commonLight
            "dark" -> s.commonDark
            else -> s.commonFollowSystem
        }
        "theme.accent" -> s.shellAccentColor to when (display) {
            "mist" -> s.shellAccentMist
            "daiqing" -> s.shellAccentDaiqing
            "dusk" -> s.shellAccentDusk
            "turquoise" -> s.shellAccentTurquoise
            "amber" -> s.shellAccentAmber
            "graphite" -> s.shellAccentGraphite
            else -> display
        }
        "shortcuts" -> s.shellShortcuts to s.shellSettingCount(count)
        else -> key to display
    }
}

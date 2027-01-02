package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsDivider
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** Original feature_catalog.dart order, labels, session requirements and AppIcons from 147aa2cb0. */
internal data class PocketFeature(val id: String, val title: String, val hint: String, val icon: Int, val needsSession: Boolean = false)

internal fun featureGroups(s: L10n, simple: Boolean): List<Pair<String, List<PocketFeature>>> = listOf(
    s.catalogCurrentChat to listOf(
        PocketFeature("session-detail", s.catalogChatDetails, s.catalogChatDetailsSummary, 0xe0af, true),
        PocketFeature("artifacts", s.catalogArtifacts, s.catalogArtifactsSummary, 0xe09d, true),
        PocketFeature("files", s.catalogFiles, s.catalogFilesSummary, 0xe01c, true),
        PocketFeature("terminal", s.catalogTerminal, s.catalogTerminalSummary, 0xe04d, true),
        PocketFeature("export", s.catalogExport, s.catalogExportSummary, 0xe043, true),
        PocketFeature("jobs", s.catalogJobs, s.catalogJobsSummary, 0xe0a7, true),
        PocketFeature("plan-goal", s.catalogPlanGoal, s.catalogPlanGoalSummary, 0xe0a5, true),
        PocketFeature("skills", s.catalogSkills, s.catalogSkillsSummary, 0xe0a2, true),
        PocketFeature("subagents", s.catalogSubagents, s.catalogSubagentsSummary, 0xe0a3, true),
        PocketFeature("reference", s.catalogReference, s.catalogReferenceSummary, 0xe0ac),
    ),
    s.catalogAutomationSection to listOf(
        PocketFeature("schedules", s.catalogSchedules, s.catalogSchedulesSummary, 0xe0a8),
    ),
    s.catalogPlugins to listOf(
        PocketFeature("plugins", s.catalogPlugins, s.catalogPluginsSummary, 0xe0a0),
        PocketFeature("cordis", "Cordis", s.catalogCordisSummary, 0xe0b2),
        PocketFeature("hive", s.hiveTitle, s.hiveSubtitle, 0xe09c),
        PocketFeature("agent-team", s.catalogAgentTeam, s.catalogAgentTeamSummary, 0xe0c9),
        PocketFeature("cot-translation", s.catalogCotTranslation, s.catalogCotTranslationSummary, 0xe0ad),
        PocketFeature("voice-input", s.catalogVoiceInput, s.catalogVoiceInputSummary, 0xe016),
    ),
    s.catalogCommunitySharingSection to listOf(
        PocketFeature("forum", s.catalogForum, s.catalogForumSummary, 0xe0c5),
        PocketFeature("community", s.catalogCommunity, s.catalogCommunitySummary, 0xe0d6),
        PocketFeature("ds-bot", "DS Bot", s.catalogBotSummary, 0xe0c4),
        PocketFeature("share-profile", s.catalogShareProfile, s.catalogShareProfileSummary, 0xe020),
    ).filterNot { simple && it.id in setOf("community", "forum") },
    s.catalogToolsSection to listOf(
        PocketFeature("search", s.catalogSearch, s.catalogSearchSummary, 0xe03a),
        PocketFeature("workspaces", s.catalogWorkspaces, s.catalogWorkspacesSummary, 0xe089),
        PocketFeature("web", s.commonWeb, s.catalogWebSummary, 0xe07c),
    ),
    s.commonSettings to listOf(
        PocketFeature("models", s.catalogModels, s.catalogModelsSummary, 0xe09e),
        PocketFeature("permission", s.catalogPermission, s.catalogPermissionSummary, 0xe083),
        PocketFeature("phone", s.catalogPhoneControl, s.catalogPhoneControlSummary, 0xe0be),
        PocketFeature("remote", s.commonRemoteHost, s.catalogRemoteSummary, 0xe07b),
    ),
)

/** Retain the pushed catalogue and scroll position only for its own login and conversation. */
internal class FeatureVisit(val conversation: String?) {
    var visible by mutableStateOf(false)
    var scroll = LazyListState()
    fun show() {
        scroll = LazyListState()
        visible = true
    }
}

internal fun featureLabel(feature: PocketFeature, botUnread: Int): String =
    if (feature.id != "ds-bot" || botUnread <= 0) feature.title
    else feature.title + " · " + if (botUnread > 99) "99+" else botUnread.toString()

// Android in 2.3.25 selected nativeActionsProvider and rendered grouped settings rows.
@Composable
internal fun AllFeaturesPage(
    strings: L10n, hasChat: Boolean, title: String?, simple: Boolean, back: () -> Unit,
    host: ChatHostModel? = null, botUnread: Int = 0, connectionMenu: (() -> Unit)? = null,
    scroll: LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    open: (String) -> Unit,
) {
    val plugins = rememberPluginEntries(host, strings, features = true)
    val sections = remember(strings, simple) { featureGroups(strings, simple) }
    PluginEntryHost(plugins?.page) {
        SettingsFrame(strings.catalogAllFeatures, strings, back, "all-features") {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("feature-list"), state = scroll,
                verticalArrangement = Arrangement.spacedBy(DshSpace.lg),
                contentPadding = PaddingValues(bottom = 24.dp)) {
                item(key = "conversation") {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(strings.catalogAllFeaturesSubtitle, Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 10.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        // A standalone manual login has no engine page for disconnecting.
                        if (connectionMenu != null) IconButton(connectionMenu, Modifier.testTag("chat-more")) {
                            ChatGlyph(0xe004, strings.commonMore)
                        }
                    }
                    DshSettingsSection {
                        DshSettingsRow(
                            if (hasChat) title?.trim()?.ifEmpty { null } ?: strings.commonUntitledChat else strings.commonNewChat,
                            Modifier.testTag("feature-conversation"),
                            subtitle = if (hasChat) strings.catalogOpenChat else null,
                            leading = { ChatGlyph(if (hasChat) 0xe0ca else 0xe0c5) },
                            onClick = back,
                        )
                    }
                }
                sections.forEach { (heading, features) ->
                    item(key = "group-" + features.first().id) {
                        DshSettingsSection(title = heading) {
                            features.forEachIndexed { index, feature ->
                                if (index > 0) DshSettingsDivider()
                                val enabled = !feature.needsSession || hasChat
                                DshSettingsRow(featureLabel(feature, botUnread), Modifier.testTag("feature-" + feature.id),
                                    subtitle = if (enabled) feature.hint else strings.catalogOpenChatFirst,
                                    leading = { ChatGlyph(feature.icon) }, enabled = enabled,
                                    onClick = if (enabled) ({ open(feature.id) }) else null)
                                if (feature.id == "voice-input") {
                                    DshSettingsDivider()
                                    DshSettingsRow(feature.title + " · " + strings.commonOpenInWeb,
                                        Modifier.testTag("feature-voice-input-web"), leading = { ChatGlyph(0xe07c) },
                                        onClick = { open("voice-input-web") })
                                }
                            }
                            if (features.any { it.id == "models" }) {
                                DshSettingsDivider()
                                DshSettingsRow(strings.catalogAllSettings, Modifier.testTag("all-settings"),
                                    leading = { ChatGlyph(0xe03a) }, onClick = { open("settings-search") })
                            }
                        }
                    }
                    if (features.any { it.id == "plugins" } && plugins != null) item(key = "plugin-host-entries") { plugins.tiles() }
                }
            }
        }
    }
}

package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.design.FeatureTile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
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

@Composable
internal fun AllFeaturesPage(
    strings: L10n, hasChat: Boolean, title: String?, simple: Boolean, back: () -> Unit, more: () -> Unit,
    host: ChatHostModel? = null, open: (String) -> Unit,
) {
    val plugins = rememberPluginEntries(host, strings, features = true)
    val sections = remember(strings, simple) { featureGroups(strings, simple) }
    val colors = MaterialTheme.colorScheme
    SettingsFrame(strings.catalogAllFeatures, strings, back, "all-features") {
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            item {
                Text(strings.catalogAllFeaturesSubtitle, Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                Surface(onClick = back, shape = RoundedCornerShape(20.dp), color = colors.surfaceContainerLow) {
                    ListItem(
                        headlineContent = { Text(if (hasChat) title?.takeIf { it.isNotBlank() } ?: strings.commonUntitledChat
                            else strings.catalogNoOpenChat) },
                        supportingContent = { Text(if (hasChat) strings.catalogOpenChat else strings.catalogOpenOrCreateChat) },
                        leadingContent = { ChatGlyph(0xe0c5, color = colors.primary) },
                        trailingContent = {
                            IconButton(more, Modifier.testTag("chat-more")) { ChatGlyph(0xe004, strings.commonMore) }
                        },
                    )
                }
            }
            sections.forEach { (heading, features) ->
                item { Text(heading, Modifier.padding(start = 8.dp, top = 24.dp, bottom = 8.dp),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.titleSmall) }
                features.chunked(2).forEach { row ->
                    item(key = row.first().id) {
                        Row(Modifier.padding(bottom = 12.dp).height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { feature ->
                                val enabled = !feature.needsSession || hasChat
                                Surface(onClick = { open(feature.id) }, enabled = enabled,
                                    modifier = Modifier.weight(1f).fillMaxHeight().testTag("feature-" + feature.id),
                                    shape = RoundedCornerShape(20.dp), color = colors.surfaceContainerLow) {
                                    Column(Modifier.padding(14.dp)) {
                                        val kind = featureKind(feature.id)
                                        if (kind != null) FeatureTile(kind, 36.dp)
                                        else ChatGlyph(feature.icon, color = if (enabled) colors.primary else colors.outline)
                                        Spacer(Modifier.height(12.dp))
                                        Text(feature.title, fontWeight = FontWeight.Medium,
                                            color = if (enabled) colors.onSurface else colors.outline)
                                        Text(if (enabled) feature.hint else strings.catalogOpenChatFirst,
                                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                    }
                                }
                            }
                            if (row.size < 2) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            if (plugins != null) item(key = "feature-plugins") { plugins() }
            item {
                TextButton(onClick = { open("settings-search") }, modifier = Modifier.fillMaxWidth().testTag("all-settings")) {
                    Text(strings.catalogAllSettings)
                }
            }
        }
    }
}

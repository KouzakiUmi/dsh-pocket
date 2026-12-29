package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGroup
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentContextUsage
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCost
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentTokenItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt

internal fun agentContextFraction(used: Long?, max: Long?) =
    if (used == null || used < 0 || max == null || max <= 0) null else (used.toDouble() / max).coerceIn(0.0, 1.0)

internal fun agentPercent(fraction: Double) = "${(fraction * 100).roundToInt()}%"

internal fun agentMoney(cost: AgentSessionCost): String {
    val prefix = when (cost.currency) {
        "USD" -> "\$"
        "CNY" -> "¥"
        "EUR" -> "€"
        else -> "${cost.currency} "
    }
    if (cost.amount > 0 && cost.amount < 0.01) return "<${prefix}0.01"
    return prefix + String.format(Locale.ROOT, "%.2f", cost.amount)
}

internal fun agentWindowName(strings: L10n, name: String) = when (name) {
    "five_hour" -> strings.agentControlWindowFiveHour
    "seven_day" -> strings.agentControlWindowWeekly
    "seven_day_opus" -> strings.agentControlWindowWeeklyOpus
    "seven_day_sonnet" -> strings.agentControlWindowWeeklySonnet
    else -> name.ifBlank { strings.agentControlLimits }
}

private fun category(strings: L10n, name: String): String {
    val base = name.removeSuffix(" (deferred)")
    val label = when (base) {
        "System prompt" -> strings.agentContextSystemPrompt
        "System tools" -> strings.agentContextSystemTools
        "MCP tools" -> strings.agentContextMcpTools
        "Custom agents" -> strings.agentContextCustomAgents
        "Memory files" -> strings.agentContextMemoryFiles
        "Skills" -> strings.agentContextSkills
        "Messages" -> strings.agentContextMessages
        "Autocompact buffer" -> strings.agentContextAutocompact
        "Free space" -> strings.agentContextFree
        else -> return name
    }
    return if (base != name) strings.agentContextDeferred(label) else label
}

@Composable
internal fun AgentUsagePanel(
    chat: AgentChat, strings: L10n, actions: AgentActivityController, openDetails: (() -> Unit)? = null,
) {
    val usage = chat.timeline.usage
    val compacting = usage.compacting || chat.activity.compacting
    val clock = remember(strings) {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
            .withLocale(Locale.forLanguageTag(strings.locale.tag)).withZone(ZoneId.systemDefault())
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (chat.hasContextInfo) DshSheetGroup(title = strings.activityUsageContext) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val live = agentContextFraction(usage.used, usage.max)
                if (live != null) UsageMeter(live, "${usage.used} / ${usage.max}")
                if (openDetails == null && chat.capabilities.context) {
                    key(usage.revision) {
                        AgentRead(strings, strings.chatReadFailed, { actions.context(chat) }) { context, refresh ->
                            if (live == null) {
                                val used = usage.used ?: context.used
                                val max = usage.max ?: context.max
                                val fraction = agentContextFraction(used, max)
                                if (fraction == null) Text(strings.agentLaneTokens(used))
                                else UsageMeter(fraction, "$used / $max")
                            }
                            ContextDetails(context, strings)
                            TextButton(refresh) { Text(strings.activityQuotaRefresh) }
                        }
                    }
                } else if (live == null && usage.used != null) {
                    Text(strings.agentLaneTokens(usage.used))
                }
                usage.compactionError?.let {
                    Text(it.ifBlank { strings.chatCommandCompactionFailed }, color = MaterialTheme.colorScheme.error)
                }
                if (openDetails != null && (chat.capabilities.context || chat.capabilities.compact)) {
                    TextButton(openDetails, Modifier.testTag("agent-usage-open-full")) { Text(strings.shellPanelOpenFull) }
                } else if (chat.capabilities.compact) {
                    TextButton(
                        { actions.ask(chat, AgentAction.Compact(usage.revision, chat.capabilities.model)) },
                        Modifier.testTag(AgentActivityTags.Compact),
                        enabled = !compacting && !chat.sending && !chat.configuring,
                    ) { Text(if (compacting) strings.agentControlCompacting else strings.agentControlCompact) }
                }
            }
        }
        usage.last?.let { tokens ->
            DshSheetGroup(title = strings.activityUsageLastRequest) {
                Column(Modifier.padding(14.dp)) {
                    Text("${strings.activityInput} · ${tokens.inputTokens}")
                    Text("${strings.activityOutput} · ${tokens.outputTokens}")
                    tokens.cacheReadTokens?.let { Text("${strings.activityCacheHit} · $it") }
                    tokens.cacheWriteTokens?.let { Text(strings.activityUsageCacheWriteTokens(it.toString())) }
                }
            }
        }
        if (usage.limits.isNotEmpty()) {
            DshSheetGroup(title = strings.agentControlLimits) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    usage.limits.forEach { limit ->
                        val name = agentWindowName(strings, limit.name)
                        val reset = limit.resetsAt?.takeIf { it > 0 }?.let {
                            strings.agentControlLimitResets(clock.format(Instant.ofEpochMilli(it)))
                        }
                        UsageMeter(limit.utilization, listOfNotNull(name, reset).joinToString(" · "))
                    }
                }
            }
        }
        usage.cost?.let { cost ->
            DshSheetGroup(title = strings.agentControlCost) {
                Text(agentMoney(cost), Modifier.padding(14.dp), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun UsageMeter(fraction: Double, label: String) {
    val color = when {
        fraction > 0.85 -> DshThemeTokens.colors.danger
        fraction >= 0.6 -> DshThemeTokens.colors.warning
        else -> MaterialTheme.colorScheme.primary
    }
    Text("${agentPercent(fraction)} · $label", style = MaterialTheme.typography.bodyMedium)
    LinearProgressIndicator(progress = { fraction.toFloat() }, modifier = Modifier.fillMaxWidth(), color = color)
}

@Composable
private fun ContextDetails(usage: AgentContextUsage, strings: L10n) {
    val groups = remember(usage, strings) {
        listOf(
            strings.agentContextMemoryFiles to usage.files,
            strings.agentContextSkills to usage.skills,
            strings.agentContextTools to usage.tools,
            strings.agentContextSystemPrompt to usage.sections,
        ).filter { it.second.isNotEmpty() }.map { (name, group) -> name to group.sortedByDescending { it.tokens } }
    }
    usage.categories.filter { it.tokens > 0 }.forEach { TokenLine(category(strings, it.name), it.tokens) }
    if (groups.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    TextButton({ expanded = !expanded }, Modifier.testTag(AgentActivityTags.Expand)) {
        Text(if (expanded) strings.commonCollapse else strings.agentContextDetail)
    }
    if (!expanded) return
    for ((title, parts) in groups) {
        Text(title, style = MaterialTheme.typography.labelMedium)
        for (item in parts.take(12)) TokenLine(partLabel(item), item.tokens)
        if (parts.size > 12) {
            TokenLine(strings.agentContextMore(parts.size.toLong() - 12), parts.drop(12).sumOf { it.tokens })
        }
    }
}

private fun partLabel(item: AgentTokenItem) = listOfNotNull(item.server, item.name).joinToString(" · ")

@Composable
private fun TokenLine(label: String, tokens: Long) {
    Text("${label.ifBlank { "—" }} · $tokens", style = MaterialTheme.typography.bodySmall)
}

package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGroup
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.chat.CachedAgentQuota
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentAccountQuota
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentContextUsage
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCost
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentTokenItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException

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
    "seven_day", "weekly" -> strings.agentControlWindowWeekly
    "seven_day_opus" -> strings.agentControlWindowWeeklyOpus
    "seven_day_sonnet" -> strings.agentControlWindowWeeklySonnet
    else -> name.takeIf { AgentAccountQuota.isDuration(it) } ?: strings.agentControlLimits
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
        val source = when (chat.backendId) {
            "claude" -> strings.activityQuotaClaudeSdk
            "acp:agy" -> "Antigravity CLI"
            else -> "Codex CLI"
        }
        if (openDetails != null && (chat.canReadQuota || chat.capabilities.context || chat.capabilities.compact)) {
            // Both actions open the same screen. Keep one stable, tappable row above any
            // incoming snapshot and present context immediately without querying the CLI.
            val topics = buildList {
                if (chat.canReadQuota) add(strings.activityQuotaTitle)
                if (chat.capabilities.context || chat.capabilities.compact) add(strings.activityUsageContext)
            }
            DshSheetGroup {
                DshSettingsRow(
                    topics.joinToString(" · "),
                    Modifier.testTag(if (chat.canReadQuota) "agent-quota-open" else "agent-usage-open-full"),
                    subtitle = source.takeIf { chat.canReadQuota }, onClick = openDetails,
                )
            }
        }
        val savedContext = if (openDetails != null && chat.capabilities.context) actions.peekContext(chat) else null
        val used = usage.used ?: savedContext?.used
        val max = usage.max ?: savedContext?.max
        // Keep context actions above the variable number of subscription windows.
        // A late quota snapshot must not move an already usable refresh or compact action.
        val showContext = chat.hasContextInfo && (openDetails == null || used != null || usage.compactionError != null)
        if (showContext) DshSheetGroup(title = strings.activityUsageContext) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val live = agentContextFraction(used, max)
                if (live != null) UsageMeter(live, "$used / $max")
                if (openDetails == null && chat.capabilities.context) {
                    key(usage.revision, usage.accountRevision, chat.capabilities.model) {
                        AgentRead(
                            strings,
                            strings.chatReadFailed,
                            initial = actions.peekContext(chat),
                            onLoad = { refresh -> actions.context(chat, refresh) },
                        ) { context, refresh ->
                            if (live == null) {
                                val used = usage.used ?: context.used
                                val max = usage.max ?: context.max
                                val fraction = agentContextFraction(used, max)
                                if (fraction == null) Text(strings.agentLaneTokens(used))
                                else UsageMeter(fraction, "$used / $max")
                            }
                            ContextDetails(context, strings, compact = chat.canReadQuota)
                            TextButton(refresh) { Text(strings.pluginsRefresh) }
                        }
                    }
                } else if (live == null && used != null) {
                    Text(strings.agentLaneTokens(used))
                }
                usage.compactionError?.let {
                    Text(it.ifBlank { strings.chatCommandCompactionFailed }, color = MaterialTheme.colorScheme.error)
                }
                if (openDetails == null && chat.capabilities.compact) {
                    TextButton(
                        { actions.ask(chat, AgentAction.Compact(usage.revision, chat.capabilities.model)) },
                        Modifier.testTag(AgentActivityTags.Compact),
                        enabled = !compacting && !chat.sending && !chat.configuring,
                    ) { Text(if (compacting) strings.agentControlCompacting else strings.agentControlCompact) }
                }
            }
        }
        if (chat.canReadQuota) {
            key(actions, chat.activity.visit, chat.activity.attachment, chat.instanceId, chat.channelName,
                chat.quotaScope, usage.accountRevision) {
                if (openDetails != null) {
                    val revision by actions.quotaRevision.collectAsState()
                    var cached by remember(revision) { mutableStateOf(actions.peekQuota(chat)) }
                    LaunchedEffect(revision) {
                        if (cached == null) cached = actions.loadCachedQuota(chat)
                    }
                    cached?.let { reading ->
                        DshSheetGroup {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(strings.chatTimelineUpdated(clock.format(reading.updatedAt)),
                                    Modifier.testTag("agent-quota-updated"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                QuotaBuckets(reading.value, strings, clock)
                            }
                        }
                    }
                } else {
                    DshSheetGroup(title = "$source · ${strings.activityQuotaTitle}") {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            AccountQuota(chat, strings, actions, clock)
                        }
                    }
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
        // Claude also reports rate-limit events on this conversation's stream. They
        // remain useful in the quick panel and when the SDK cannot read a snapshot.
        if (usage.limits.isNotEmpty() && (!chat.canReadQuota || chat.backendId == "claude")) {
            DshSheetGroup(title = if (chat.backendId == "claude") strings.activityQuotaSessionEvents
                else "CLI · ${strings.agentControlLimits}") {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    usage.limits.forEach { limit ->
                        val name = agentWindowName(strings, limit.name)
                        val reset = limit.resetsAt?.takeIf { it > 0 }?.let {
                            strings.agentControlLimitResets(clock.format(Instant.ofEpochMilli(it)))
                        }
                        QuotaMeter(strings, name, limit.utilization, reset)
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

/** Only a transient failure may leave the last verified reading on screen. */
@Composable
private fun AccountQuota(chat: AgentChat, strings: L10n, actions: AgentActivityController, clock: DateTimeFormatter) {
    val initial = remember { actions.peekQuota(chat) }
    val initiallyFresh = remember { initial?.isFresh() == true }
    var attempt by remember { mutableIntStateOf(0) }
    var reading by remember { mutableStateOf<CachedAgentQuota?>(initial) }
    var warning by remember(attempt) { mutableStateOf<AgentAccountQuota.Status?>(null) }
    var loading by remember(attempt) { mutableStateOf(!(attempt == 0 && initiallyFresh)) }
    LaunchedEffect(attempt) {
        if (attempt == 0 && initiallyFresh) {
            loading = false
            return@LaunchedEffect
        }
        if (attempt == 0 && reading == null) {
            val disk = try {
                actions.loadCachedQuota(chat)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (disk != null) {
                reading = disk
                if (disk.isFresh()) {
                    loading = false
                    return@LaunchedEffect
                }
            }
        }
        val result = try {
            actions.quota(chat, refresh = attempt > 0)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val status = result?.value?.status ?: AgentAccountQuota.Status.Unavailable
        if (status == AgentAccountQuota.Status.Unavailable || status == AgentAccountQuota.Status.Limited) {
            reading = actions.peekQuota(chat)
            warning = status
        } else reading = result
        loading = false
    }
    val quota = reading?.value
    val message = when (warning ?: quota?.status) {
        null -> strings.activityQuotaUnavailable
        AgentAccountQuota.Status.Api -> strings.activityQuotaApi(when (chat.backendId) {
            "claude" -> "Claude"
            "acp:agy" -> "Antigravity"
            else -> "ChatGPT"
        })
        AgentAccountQuota.Status.SignedOut -> strings.activityQuotaSignedOut
        AgentAccountQuota.Status.Auth -> strings.activityQuotaAuthError
        AgentAccountQuota.Status.Denied -> strings.activityQuotaPermissionDenied
        AgentAccountQuota.Status.Limited -> strings.activityQuotaRateLimited
        AgentAccountQuota.Status.Unsupported -> strings.activityQuotaUnsupported
        AgentAccountQuota.Status.Unavailable -> strings.activityQuotaUnavailable
        AgentAccountQuota.Status.Reported -> null
    }
    if (message != null && !loading) Text(message, Modifier.testTag("agent-quota-status"))
    reading?.takeIf { it.value.status == AgentAccountQuota.Status.Reported }?.updatedAt?.let {
        Text(strings.chatTimelineUpdated(clock.format(it)), Modifier.testTag("agent-quota-updated"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (quota != null) QuotaBuckets(quota, strings, clock)
    if (quota?.status != AgentAccountQuota.Status.Api && quota?.status != AgentAccountQuota.Status.Unsupported) {
        TextButton({ attempt++ }, Modifier.testTag("agent-quota-refresh"), enabled = !loading) {
            if (loading && (reading == null || attempt > 0)) {
                CircularProgressIndicator(Modifier.size(16.dp).testTag("agent-quota-loading"), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(strings.activityQuotaRefresh)
        }
    }
}

@Composable
private fun QuotaBuckets(quota: AgentAccountQuota, strings: L10n, clock: DateTimeFormatter) {
    val buckets = quota.buckets
    buckets.forEachIndexed { index, bucket ->
        if (index > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
        if (buckets.size > 1 || !bucket.label.equals("codex", ignoreCase = true)) {
            Text(bucket.label, style = MaterialTheme.typography.titleSmall)
        }
        bucket.windows.forEach { window ->
            val name = agentWindowName(strings, window.name)
            val reset = window.resetsAt?.let { strings.agentControlLimitResets(clock.format(it)) }
            val used = window.utilization
            if (used != null) QuotaMeter(strings, name, used, reset)
            else window.remainingAmount?.let { count ->
                Text(strings.activityQuotaRemainingCount(name, count.toString()), style = MaterialTheme.typography.bodyMedium)
                if (reset != null) Text(reset, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val balance = if (bucket.unlimited) "∞" else bucket.balance
        if (balance != null) Text("${strings.engineAccountBalance} · $balance")
    }
}

@Composable
private fun QuotaMeter(strings: L10n, name: String, fraction: Double, reset: String?) {
    Text(strings.agentControlLimitUsed(name, agentPercent(fraction)), style = MaterialTheme.typography.bodyMedium)
    UsageBar(fraction)
    if (reset != null) Text(reset, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun UsageMeter(fraction: Double, label: String) {
    Text("${agentPercent(fraction)} · $label", style = MaterialTheme.typography.bodyMedium)
    UsageBar(fraction)
}

@Composable
private fun UsageBar(fraction: Double) {
    val color = when {
        fraction > 0.85 -> DshThemeTokens.colors.danger
        fraction >= 0.6 -> DshThemeTokens.colors.warning
        else -> MaterialTheme.colorScheme.primary
    }
    LinearProgressIndicator(progress = { fraction.toFloat() }, modifier = Modifier.fillMaxWidth(), color = color)
}

@Composable
private fun ContextDetails(usage: AgentContextUsage, strings: L10n, compact: Boolean) {
    val groups = remember(usage, strings) {
        listOf(
            strings.agentContextMemoryFiles to usage.files,
            strings.agentContextSkills to usage.skills,
            strings.agentContextTools to usage.tools,
            strings.agentContextSystemPrompt to usage.sections,
        ).filter { it.second.isNotEmpty() }.map { (name, group) -> name to group.sortedByDescending { it.tokens } }
    }
    val categories = usage.categories.filter { it.tokens > 0 }
    val foldCategories = compact && categories.size > 2
    if (!foldCategories) categories.forEach { TokenLine(category(strings, it.name), it.tokens) }
    if (groups.isEmpty() && !foldCategories) return
    var expanded by remember { mutableStateOf(false) }
    TextButton({ expanded = !expanded }, Modifier.testTag(AgentActivityTags.Expand)) {
        Text(if (expanded) strings.commonCollapse else strings.agentContextDetail)
    }
    if (!expanded) return
    if (foldCategories) categories.forEach { TokenLine(category(strings, it.name), it.tokens) }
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

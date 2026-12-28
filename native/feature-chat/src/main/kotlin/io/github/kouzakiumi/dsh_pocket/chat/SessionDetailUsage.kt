package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.Locale
import kotlin.math.roundToInt

/** The reference has no authoritative prices. Leave unknown provider/model routes unpriced. */
internal data class TokenPricing(val currency: String, val input: Double, val hit: Double, val output: Double) {
    val symbol get() = if (currency == "USD") "$" else "¥"

    fun estimate(usage: SessionUsage) =
        ((usage.uncachedInput + usage.cacheWrite) * input + usage.cacheRead * hit + usage.output * output) / 1e6
}

private val knownPricing: Map<String, TokenPricing> = emptyMap()

fun sessionPercent(fraction: Double) =
    if (fraction > 0 && fraction < .01) "<1%" else "${(fraction * 100).roundToInt()}%"

@Composable
internal fun contextTone(fraction: Double) = when {
    fraction > .85 -> DshThemeTokens.colors.danger
    fraction >= .6 -> DshThemeTokens.colors.warning
    else -> MaterialTheme.colorScheme.primary
}

val LocalSessionContextFraction = compositionLocalOf<Double?> { null }

/** The main reader is mounted behind the detail view. Share one cold read between the ring and the tab. */
@Composable
fun sessionContextFraction(frame: NativeChatFrame): Double? {
    val owner = frame.actions ?: return null
    LaunchedEffect(owner) {
        owner.usage.map { it.seed }.distinctUntilChanged().collect { ticket ->
            if (ticket != null) owner.seedUsage(ticket)
        }
    }
    return key(owner) { owner.usage.collectAsState().value.usage.fraction }
}

@Composable
internal fun sessionUsage(frame: NativeChatFrame, turns: List<SessionTurn>): UsageSnapshot {
    val owner = frame.actions
    val live = key(owner) { owner?.usage?.collectAsState()?.value ?: UsageSnapshot(seed = null) }
    // A pre-projection host can still show the counts of the loaded turns.
    return remember(live, turns) {
        if (live.hasTokenUsage) live else {
            val loaded = turns.fold(SessionTurnUsage()) { total, turn -> total + turn.usage }
            live.copy(usage = live.usage.copy(uncachedInput = loaded.uncachedInput, output = loaded.output,
                cacheRead = loaded.cacheRead, cacheWrite = loaded.cacheWrite))
        }
    }
}

@Composable
fun SessionUsageChoice(frame: NativeChatFrame, s: L10n, onOpen: () -> Unit) {
    val owner = frame.actions ?: return
    val usage = key(owner) { owner.usage.collectAsState().value.usage }
    val fraction = usage.fraction ?: return
    val window = usage.contextWindow ?: return
    TextButton(onOpen, Modifier.fillMaxWidth().testTag("plus-context")) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.activityUsageContext + " · " + sessionPercent(fraction), Modifier.weight(1f))
                Text(sessionTokenLabel(usage.contextTokens ?: 0L) + " / " + sessionTokenLabel(window))
            }
            LinearProgressIndicator(progress = { fraction.toFloat() }, modifier = Modifier.fillMaxWidth(),
                color = contextTone(fraction))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionUsageSheet(
    frame: NativeChatFrame, s: L10n, model: ModelSelection?, close: () -> Unit, footer: @Composable () -> Unit,
) {
    DshBottomSheet(close, title = s.activityUsage, closeContentDescription = s.commonClose, showDragHandle = false) {
        SessionContextTab(frame, s, model, footer)
    }
}

@Composable
fun SessionContextTab(frame: NativeChatFrame, s: L10n, model: ModelSelection? = null,
                      sheetFooter: (@Composable () -> Unit)? = null) {
    val turns = remember(frame.artifactLog) { sessionTurns(frame.artifactLog) }
    val owner = frame.actions
    val live = sessionUsage(frame, turns)
    SessionUsageContent(live.usage, turns, s, model?.let { knownPricing["${it.provider}/${it.model}"] },
        if (live.failed && owner != null) owner::retryUsage else null, sheetFooter)
}

@Composable
internal fun SessionUsageContent(usage: SessionUsage, turns: List<SessionTurn>, s: L10n,
                                 pricing: TokenPricing? = null, retry: (() -> Unit)? = null,
                                 sheetFooter: (@Composable () -> Unit)? = null) {
    val recent = remember(turns) { turns.asReversed().filterNot { it.usage.isEmpty }.take(12) }
    val peak = recent.maxOfOrNull { it.usage.total }?.coerceAtLeast(1L) ?: 1L
    val speed = remember(turns) { sessionSpeedLabel(sessionSpeed(turns)) }
    val muted = DshThemeTokens.colors.textTertiary
    val size = if (sheetFooter != null) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
    LazyColumn(size.testTag("context-usage"), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text(s.activityUsageContext, style = MaterialTheme.typography.titleMedium)
            UsageCard {
                val fraction = usage.fraction
                val window = usage.contextWindow
                if (fraction == null || window == null) {
                    Text(s.activityUsageWaiting, color = muted)
                } else {
                    Text(if (usage.projectedTokens != null) s.activityUsageProjected else s.activityUsageLastRequest,
                        style = MaterialTheme.typography.bodySmall, color = muted)
                    val tone = contextTone(fraction)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(sessionPercent(fraction), Modifier.weight(1f).testTag("context-fraction"),
                            style = MaterialTheme.typography.headlineMedium,
                            color = if (fraction >= .6) tone else MaterialTheme.colorScheme.onSurface)
                        Text(sessionTokenLabel(usage.contextTokens ?: 0L) + " / " + sessionTokenLabel(window),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    LinearProgressIndicator(progress = { fraction.toFloat() }, color = tone, modifier = Modifier.fillMaxWidth())
                    val breakdown = listOfNotNull(
                        usage.systemTokens?.takeIf { it > 0 }?.let { s.activityUsageSystemTokens(sessionTokenLabel(it)) },
                        usage.toolsTokens?.takeIf { it > 0 }?.let { s.activityUsageToolTokens(sessionTokenLabel(it)) },
                        usage.messageTokens?.takeIf { it > 0 }?.let { s.activityUsageMessageTokens(sessionTokenLabel(it)) },
                    )
                    if (breakdown.isNotEmpty()) {
                        Text(breakdown.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = muted)
                        Text(s.activityUsageBreakdownEstimate, style = MaterialTheme.typography.bodySmall, color = muted)
                    }
                    if (fraction > .85) Text(s.activityUsageContextFull, Modifier.testTag("context-limit"),
                        style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.warning)
                }
                if (retry != null) TextButton(onClick = retry, modifier = Modifier.testTag("context-retry")) {
                    Text(s.commonFailedTryAgain)
                }
            }
        }
        item {
            Text(s.activityUsageChat, style = MaterialTheme.typography.titleMedium)
            UsageCard {
                val stats = listOfNotNull(
                    sessionTokenLabel(usage.input) to s.activityUsageCumulativeInput,
                    sessionTokenLabel(usage.output) to s.activityOutput,
                    (usage.hitRate?.let(::sessionPercent) ?: "—") to s.activityCacheHit,
                    speed?.let { it to s.hubSessionTokenSpeed },
                )
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth.value / androidx.compose.ui.platform.LocalDensity.current.fontScale <
                        stats.size * 72) 2 else stats.size
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (group in stats.chunked(columns)) Row(Modifier.fillMaxWidth()) {
                            group.forEach { (value, label) ->
                                Column(Modifier.weight(1f)) {
                                    Text(value, style = MaterialTheme.typography.titleLarge)
                                    Text(label, color = muted, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                val notes = listOfNotNull(
                    usage.turns?.takeIf { it > 0 }?.let { s.activityUsageTurns(it) },
                    usage.cacheWrite.takeIf { it > 0 }?.let { s.activityUsageCacheWriteTokens(sessionTokenLabel(it)) },
                    pricing?.let { s.activityUsageEstimatedCost(it.symbol, String.format(Locale.ROOT, "%.4f", it.estimate(usage))) },
                    s.activityUsageInputIncludesCache,
                )
                Text(notes.joinToString(" · "), color = muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (sheetFooter != null) {
            item { sheetFooter() }
            return@LazyColumn
        }
        if (recent.isNotEmpty()) item { Text(s.hubSessionTurnUsage, style = MaterialTheme.typography.titleMedium) }
        items(recent) { turn ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(s.hubSessionTurn(turn.turn.toLong()), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { turn.usage.total.toFloat() / peak }, modifier = Modifier.weight(1f))
                Text(sessionTokenLabel(turn.usage.total), style = MaterialTheme.typography.bodySmall)
            }
            val meta = listOfNotNull(turn.durationMs?.let { sessionSpanLabel(it, s) },
                sessionSpeedLabel(turn.speed)?.let { s.activityStepTokenSpeed(it) },
                turn.usage.cacheHitRate?.let { s.hubSessionCacheHit(sessionPercent(it)) })
            if (meta.isNotEmpty()) Text(meta.joinToString(" · "), color = muted, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun UsageCard(content: @Composable ColumnScope.() -> Unit) {
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    Surface(Modifier.fillMaxWidth().padding(top = 8.dp), shape = style.groupShape(),
        color = surfaces.card.effectiveFill(surfaces.blurEnabled),
        border = BorderStroke(style.borderWidth, surfaces.card.hairline)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content)
    }
}

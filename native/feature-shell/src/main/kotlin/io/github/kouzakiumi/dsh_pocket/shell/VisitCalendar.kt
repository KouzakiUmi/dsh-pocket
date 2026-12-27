package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshBeat
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshFeedback
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.delay
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.ceil

@Composable
internal fun RecordVisits(journal: VisitJournal) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(journal, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                journal.refresh()
                val now = ZonedDateTime.now()
                val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
                delay(Duration.between(now, midnight).toMillis() + 1000L)
            }
        }
    }
}

private fun VisitDays.milestone(s: L10n): String? = when {
    !lit -> null
    days.size == 1 -> s.visitMilestoneFirst
    else -> when (streak) {
        3 -> s.visitMilestone3
        7 -> s.visitMilestone7
        14 -> s.visitMilestone14
        30 -> s.visitMilestone30
        100 -> s.visitMilestone100
        365 -> s.visitMilestone365
        else -> null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VisitCalendar(journal: VisitJournal, s: L10n, reducedMotion: Boolean, close: () -> Unit) {
    val data = journal.value
    val today = data?.today
    val feedback = LocalDshFeedback.current
    LaunchedEffect(today) {
        if (today != null) {
            if (!reducedMotion) delay(280)
            journal.refresh(light = true)
            if (!data.lit) feedback.emit(DshBeat.Tap)
        }
    }
    DshBottomSheet(close, Modifier.testTag("visit-calendar"), title = s.visitCalendarTitle,
        closeContentDescription = s.commonClose) {
        if (data == null) {
            TextButton(onClick = close) { Text(s.commonClose) }
            return@DshBottomSheet
        }
        val locale = Locale.forLanguageTag(s.locale.name.lowercase())
        val firstDow = WeekFields.of(locale).firstDayOfWeek
        val current = YearMonth.from(data.today)
        var month by remember(current) { mutableStateOf(current) }
        val earliest = YearMonth.from(data.days.minOrNull() ?: data.today).coerceAtMost(current)
        val counts = data.displayed
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ month = month.minusMonths(1) }, enabled = month > earliest,
                    modifier = Modifier.semantics { contentDescription = s.visitMonthPrevious }) { Text("‹", fontSize = 26.sp) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    val format = android.text.format.DateFormat.getBestDateTimePattern(locale, "yMMMM")
                    Text(month.format(DateTimeFormatter.ofPattern(format, locale)),
                        Modifier.clickable { month = current }, style = MaterialTheme.typography.titleMedium)
                }
                TextButton({ month = month.plusMonths(1) }, enabled = month < current,
                    modifier = Modifier.semantics { contentDescription = s.visitMonthNext }) { Text("›", fontSize = 26.sp) }
            }
            val start = (month.atDay(1).dayOfWeek.value - firstDow.value + 7) % 7
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { n ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text(firstDow.plus(n.toLong()).getDisplayName(TextStyle.NARROW, locale),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            repeat((start + month.lengthOfMonth() + 6) / 7) { week ->
                Row(Modifier.fillMaxWidth().height(40.dp)) {
                    repeat(7) { dow ->
                        val day = week * 7 + dow + 1 - start
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                            if (day in 1..month.lengthOfMonth()) {
                                val date = month.atDay(day)
                                val yes = date in counts
                                val currentDay = date == data.today
                                val description = date.format(DateTimeFormatter.ofPattern("MMM d", locale))
                                val scale by animateFloatAsState(if (yes) 1f else 0.87f,
                                    tween(if (reducedMotion) 0 else if (currentDay) 900 else 180), label = "day")
                                val colors = MaterialTheme.colorScheme
                                val color = if (yes) colors.primary else colors.surfaceContainerHighest
                                Box(Modifier.size(33.dp).scale(scale).background(color, CircleShape)
                                    .clearAndSetSemantics {
                                        contentDescription = if (yes) s.visitDayCame(description) else description
                                    }, contentAlignment = Alignment.Center) {
                                    Text(day.toString(), color = when {
                                        yes -> colors.onPrimary
                                        date > data.today -> colors.onSurfaceVariant.copy(alpha = .38f)
                                        else -> colors.onSurfaceVariant
                                    }, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                for ((label, count) in listOf(s.visitStreakLabel to data.streak,
                    s.visitThisMonth to counts.count { YearMonth.from(it) == month }, s.visitInAll to counts.size)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label, style = MaterialTheme.typography.labelMedium)
                        Text("$count " + s.visitDaysUnit(count.toLong()), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            data.milestone(s)?.takeIf { month == current }?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            HorizontalDivider(Modifier.padding(vertical = 14.dp))
            TalkHeatmap(data, s, firstDow, locale)
            Spacer(Modifier.height(20.dp))
        }
    }
}

internal fun heatRange(today: LocalDate, first: DayOfWeek): List<LocalDate> {
    val index = 52 * 7 + (today.dayOfWeek.value - first.value + 7) % 7
    val start = today.minusDays(index.toLong())
    return List(index + 1) { start.plusDays(it.toLong()) }
}

internal fun heatCap(turns: List<Int>): Int {
    val sorted = turns.filter { it > 0 }.sorted()
    return sorted.getOrNull(ceil(sorted.size * 0.9).toInt() - 1)?.coerceAtLeast(4) ?: 4
}

internal fun heatLevel(turns: Int, cap: Int) = ceil(turns * 4.0 / cap).toInt().coerceIn(0, 4)

@Composable
private fun TalkHeatmap(data: VisitDays, s: L10n, first: DayOfWeek, locale: Locale) {
    val year = remember(data.today, first) { heatRange(data.today, first) }
    val turns = remember(year, data.counts) { year.map { data.counts[it] ?: 0 } }
    val cap = remember(turns) { heatCap(turns) }
    val total = turns.sumOf { it.toLong() }
    val best = turns.maxOrNull() ?: 0
    var chosen by remember(year) { mutableStateOf<LocalDate?>(null) }
    val selected = chosen
    val number = if (selected == null) total else (data.counts[selected] ?: 0).toLong()
    val date = DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMEd"), locale)
    val colors = MaterialTheme.colorScheme
    val palette = listOf(colors.onSurface.copy(alpha = .08f)) +
        listOf(.28f, .5f, .74f, 1f).map { colors.primary.copy(alpha = it) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(selected?.format(date) ?: s.talkHeatPastYear, style = MaterialTheme.typography.titleSmall)
        Text("$number " + s.talkHeatTurnsUnit(number))
    }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = 52)
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(Modifier.width(22.dp)) {
            Spacer(Modifier.height(18.dp))
            repeat(7) { i ->
                Text(if (i % 2 == 1) first.plus(i.toLong()).getDisplayName(TextStyle.NARROW, locale) else "",
                    Modifier.height(16.dp), fontSize = 10.sp, lineHeight = 12.sp)
            }
        }
        LazyRow(state = state, modifier = Modifier.weight(1f).testTag("visit-heatmap")) {
            items(53) { week ->
                val start = week * 7
                val firstOfMonth = year.getOrNull(start)
                Column(Modifier.width(16.dp)) {
                    val label = if (firstOfMonth != null && firstOfMonth.dayOfMonth <= 7) firstOfMonth.monthValue.toString() else ""
                    Text(label, Modifier.height(18.dp), fontSize = 10.sp, lineHeight = 12.sp)
                    repeat(7) { i ->
                        val day = year.getOrNull(start + i) ?: return@repeat
                        val value = turns[start + i]
                        val shade = heatLevel(value, cap)
                        val description = day.format(date) + " " + value + " " + s.talkHeatTurnsUnit(value.toLong())
                        Box(Modifier.size(16.dp).clickable { chosen = if (day == selected) null else day }
                            .semantics { contentDescription = description }.padding(1.5.dp)
                            .background(palette[shade], RoundedCornerShape(3.dp))
                            .then(if (day == selected) Modifier.border(1.dp, colors.onSurface, RoundedCornerShape(3.dp))
                                else Modifier))
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(if (best == 0) s.talkHeatEmpty else s.talkHeatBest(best.toLong()),
            Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
        Text(s.talkHeatLess, style = MaterialTheme.typography.labelSmall)
        palette.forEach { color -> Box(Modifier.size(13.dp).padding(1.dp).background(color, RoundedCornerShape(2.dp))) }
        Text(s.talkHeatMore, style = MaterialTheme.typography.labelSmall)
    }
}

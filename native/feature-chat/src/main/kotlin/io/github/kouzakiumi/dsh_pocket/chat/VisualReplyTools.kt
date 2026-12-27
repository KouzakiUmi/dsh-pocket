package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.kouzakiumi.dsh_pocket.core.design.DshBeat
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshFeedback
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** At most 30 rows. Keep ticks with the message's lazy-list state, not the host or an outgoing reply. */
@Composable
internal fun ReplyChecklist(part: ReplyPart.Checklist, s: L10n) {
    val feedback = LocalDshFeedback.current
    var bits by rememberSaveable(part) { mutableIntStateOf(part.checked.fold(0) { sum, i -> sum or (1 shl i) }) }
    val done = Integer.bitCount(bits)
    val total = part.items.size
    val all = done == total
    val accent = if (all) DshThemeTokens.colors.success else MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(part.label ?: if (all) s.viewUiChecklistAllDone else "", Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge)
            if (done > 0) TextButton(onClick = { bits = 0 }) { Text(s.viewUiChecklistClear) }
            Text(s.viewUiChecklistProgress(done.toLong(), total.toLong()), color = accent)
        }
        LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth(), color = accent)
        part.items.forEachIndexed { i, item ->
            val flag = 1 shl i
            val checked = bits and flag != 0
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("dsh-ui-check-$i")
                .toggleable(checked, role = Role.Checkbox) {
                    bits = bits xor flag
                    feedback.emit(if (Integer.bitCount(bits) == total) DshBeat.Success else DshBeat.Tick)
                }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.label, color = if (checked) DshThemeTokens.colors.textTertiary else LocalContentColor.current,
                        textDecoration = if (checked) TextDecoration.LineThrough else TextDecoration.None)
                    item.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
}

internal fun visualTimerDate(raw: String, zone: ZoneId = ZoneId.systemDefault()): Long {
    val date = raw.replaceFirst(' ', 'T')
    return when {
        'T' !in date -> LocalDate.parse(date).atStartOfDay(zone).toInstant()
        else -> runCatching { OffsetDateTime.parse(date).toInstant() }
            .getOrElse { LocalDateTime.parse(date).atZone(zone).toInstant() }
    }.toEpochMilli()
}

/** The morning after a daylight saving change is still one calendar day later. */
internal fun visualCalendarSpan(from: Long, to: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
    val start = Instant.ofEpochMilli(from).atZone(zone)
    val end = Instant.ofEpochMilli(to).atZone(zone)
    var days = ChronoUnit.DAYS.between(start.toLocalDate(), end.toLocalDate())
    if (start.plusDays(days).isAfter(end)) days--
    return days to Duration.between(start.plusDays(days), end).toMillis()
}

internal fun visualClockText(ms: Long): String {
    fun two(value: Long) = value.toString().padStart(2, '0')
    val seconds = ms.coerceAtLeast(0) / 1000
    val hours = if (seconds >= 3600) "${seconds / 3600}:" else ""
    return hours + two(seconds / 60 % 60) + ":" + two(seconds % 60)
}

private fun L10n.alarmLength(seconds: Int) = buildList {
    if (seconds >= 3600) add(viewTimerAlarmHours(seconds / 3600L))
    if (seconds / 60 % 60 > 0) add(viewTimerAlarmMinutes(seconds / 60L % 60))
    if (seconds % 60 > 0) add(viewTimerAlarmSeconds(seconds % 60L))
}.joinToString(" ")

@Composable
internal fun ReplyTimer(part: ReplyPart.Timer, title: String?, s: L10n) {
    val until = part.until
    val countdown = part.seconds > 0
    val total = part.seconds * 1000L
    val feedback = LocalDshFeedback.current
    val alarm by rememberUpdatedState(LocalVisualTimerAlarm.current)
    val id = rememberSaveable(part) { UUID.randomUUID().toString() }
    var started by rememberSaveable(part) { mutableLongStateOf(0L) }
    var banked by rememberSaveable(part) { mutableLongStateOf(0L) }
    var now by remember(part) { mutableLongStateOf(System.currentTimeMillis()) }
    var resumed by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    val inSight = resumed && visible && LocalWindowInfo.current.isWindowFocused
    val running = started > 0L
    val elapsed = banked + if (running) (now - started).coerceAtLeast(0L) else 0L
    val finished = countdown && elapsed >= total
    val deadline = if (countdown && running) started + total - banked else null
    fun notify(at: Long?) {
        if (countdown) alarm?.invoke(VisualTimerAlarm(id, at, s.viewTimerAlarmChannel,
            part.label ?: title ?: s.viewUiTimerDone, s.viewTimerAlarmText(s.alarmLength(part.seconds)), s.viewUiTimerDone))
    }
    LifecycleResumeEffect(part) {
        now = System.currentTimeMillis()
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    LaunchedEffect(started, resumed, visible, until) {
        if (resumed && visible && (running || until != null)) {
            while (isActive) {
                now = System.currentTimeMillis()
                if (deadline != null && now >= deadline) break
                delay(if (!countdown && until == null) 100L else 250L)
            }
        }
    }
    // The visible card takes over for the final two seconds. Scrolling it off screen or leaving
    // the app during that interval hands the same deadline back to the platform notification.
    var watched by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            if (watched && started > 0) {
                val end = started + total - banked
                if (end > System.currentTimeMillis()) notify(end)
            }
        }
    }
    LaunchedEffect(inSight, deadline, finished, deadline != null && deadline - now <= 2000) {
        if (deadline != null && finished) {
            if (watched && inSight) feedback.emit(DshBeat.Success)
            watched = false
            banked = total
            started = 0
        } else if (deadline != null) {
            val watch = inSight && deadline - now <= 2000
            if (watch != watched) {
                watched = watch
                notify(if (watch) null else deadline)
            }
        }
    }
    Column(Modifier.fillMaxWidth().onGloballyPositioned {
        val bounds = it.boundsInWindow()
        visible = it.size.height > 0 && bounds.width * bounds.height >= it.size.width * it.size.height * .5f
    }.testTag("dsh-ui-timer"), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (until != null) {
            val passed = now > until
            val (days, rest) = visualCalendarSpan(minOf(now, until), maxOf(now, until))
            Text(part.label ?: if (passed) s.viewUiTimerSinceTitle else s.viewUiTimerLeftTitle)
            Text(if (passed) s.viewUiTimerSince(days, visualClockText(rest)) else s.viewUiTimerLeft(days, visualClockText(rest)),
                style = MaterialTheme.typography.headlineSmall)
            Text(Instant.ofEpochMilli(until).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),
                style = MaterialTheme.typography.labelSmall)
        } else {
            part.label?.let { Text(it, style = MaterialTheme.typography.labelLarge) }
            val value = if (countdown) visualClockText((total - elapsed).coerceAtLeast(0L) + 999)
                else visualClockText(elapsed) + "." + (elapsed / 100 % 10)
            Box(Modifier.size(166.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(progress = {
                    if (countdown) (elapsed.toFloat() / total).coerceIn(0f, 1f) else elapsed % 60000 / 60000f
                }, modifier = Modifier.fillMaxSize(), color = if (finished) DshThemeTokens.colors.success else MaterialTheme.colorScheme.primary)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(value, style = MaterialTheme.typography.headlineSmall)
                    if (finished) Text(s.viewUiTimerDone, color = DshThemeTokens.colors.success)
                    else if (!running && banked > 0) Text(s.viewUiTimerPaused)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(enabled = running || banked > 0, onClick = {
                    started = 0
                    banked = 0
                    watched = false
                    notify(null)
                }) { ChatGlyph(0xe039, s.viewUiTimerReset) }
                Button(onClick = {
                    now = System.currentTimeMillis()
                    watched = false
                    if (running) {
                        banked += (now - started).coerceAtLeast(0L)
                        started = 0
                        notify(null)
                    } else {
                        if (finished) banked = 0
                        started = now
                        notify(now + total - banked)
                    }
                }) {
                    ChatGlyph(if (running) 0xe04a else 0xe049, size = 18, color = LocalContentColor.current)
                    Spacer(Modifier.width(8.dp))
                    Text(if (running) s.viewUiTimerPause else if (!finished && banked > 0) s.viewUiTimerResume else s.viewUiTimerStart)
                }
            }
        }
    }
}

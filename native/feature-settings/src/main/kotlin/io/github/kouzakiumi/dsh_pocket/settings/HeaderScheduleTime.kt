package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

internal fun ScheduleTask.scheduledInstant(): Instant? =
    scheduledAt?.let { runCatching { Instant.parse(it) }.getOrNull() }

internal fun headerTasks(catalog: List<ScheduleTask>, session: String): List<ScheduleTask> =
    filterSessionSchedules(catalog, session).sortedWith(compareBy(nullsLast()) { it.scheduledInstant() })

internal fun scheduleStamp(at: Instant, now: ZonedDateTime, strings: L10n): String {
    val local = at.atZone(now.zone)
    val clock = local.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
    val date = strings.commonMonthDay(local.monthValue.toString(), local.dayOfMonth.toLong())
    return when (ChronoUnit.DAYS.between(now.toLocalDate(), local.toLocalDate())) {
        0L -> strings.viewScheduleToday(clock)
        1L -> strings.viewScheduleTomorrow(clock)
        -1L -> strings.viewScheduleYesterday(clock)
        in 2L..6L -> strings.viewScheduleWeekday(strings.viewScheduleWeekdayName(local.dayOfWeek.value.toString()), clock)
        else -> if (local.year == now.year) strings.viewScheduleDate(date, clock)
            else strings.viewScheduleYearDate(local.year.toString(), date, clock)
    }
}

private const val DAY_MS = 86_400_000L
private fun unitMillis(ms: Long) = when {
    ms >= 3_600_000 -> 3_600_000L
    ms >= 60_000 -> 60_000L
    else -> 1_000L
}

internal fun scheduleRelative(at: Instant, now: ZonedDateTime, strings: L10n): String {
    val delta = Duration.between(now, at.atZone(now.zone)).toMillis()
    val ms = abs(delta)
    if (ms == 0L) return strings.viewScheduleDue
    val ahead = delta > 0
    if (ms >= DAY_MS) {
        val days = abs(ChronoUnit.DAYS.between(now.toLocalDate(), at.atZone(now.zone).toLocalDate())).coerceAtLeast(1)
        return if (ahead) strings.viewScheduleDaysAhead(days) else strings.viewScheduleDaysOverdue(days)
    }
    val unit = unitMillis(ms)
    val count = if (ahead) (ms + unit - 1) / unit else (ms / unit).coerceAtLeast(1)
    return when (unit) {
        3_600_000L -> if (ahead) strings.viewScheduleHoursAhead(count) else strings.viewScheduleHoursOverdue(count)
        60_000L -> if (ahead) strings.viewScheduleMinutesAhead(count) else strings.viewScheduleMinutesOverdue(count)
        else -> if (ahead) strings.viewScheduleSecondsAhead(count) else strings.viewScheduleSecondsOverdue(count)
    }
}

internal fun scheduleRetick(at: Instant?, now: ZonedDateTime): Long {
    val midnight = Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(now.zone)).toMillis().coerceAtLeast(1)
    if (at == null) return midnight
    val delta = Duration.between(now.toInstant(), at).toMillis()
    val ms = abs(delta)
    val unit = unitMillis(ms)
    val wait = when {
        ms == 0L -> 1L
        ms >= DAY_MS -> if (delta < 0) midnight else ms - DAY_MS + 1
        delta < 0 -> ((ms / unit).coerceAtLeast(1) + 1) * unit - ms
        ms <= unit -> if (unit > 1000) 1 else ms
        else -> ms - ((ms - 1) / unit) * unit
    }
    return minOf(midnight, wait.coerceAtLeast(1))
}

/** First run is always the Host's committed time. Predict at most two subsequent
 * runs in the rule's time zone, skipping non-existent local times during DST. */
internal fun scheduleRuns(task: ScheduleTask, zone: ZoneId): List<Instant> {
    val first = task.scheduledInstant() ?: return emptyList()
    val result = mutableListOf(first)
    if (!task.recurring || task.isCustomRule) return result
    if (task.kind == "every") {
        val step = task.everySeconds?.takeIf { it >= ScheduleEveryTiming.MIN_SECONDS }?.toLong() ?: return result
        return listOf(first, first.plusSeconds(step), first.plusSeconds(step * 2))
    }
    val draft = ScheduleDraft.fromTask(task, zone.id)
    val clock = runCatching { ZoneId.of(draft.timeZone) }.getOrNull() ?: return result
    val cron = if (draft.kind == ScheduleRepeatKind.Cron) tryParseScheduleCron(draft.expression) ?: return result else null
    val horizon = if (cron != null) 366 * 8 else if (draft.kind == ScheduleRepeatKind.Monthly) 732 else 15
    val start = first.atZone(clock).toLocalDate()
    for (i in 0 until horizon) {
        val day = start.plusDays(i.toLong())
        val matches = when (draft.kind) {
            ScheduleRepeatKind.Daily -> true
            ScheduleRepeatKind.Weekdays -> day.dayOfWeek.value <= 5
            ScheduleRepeatKind.Weekly -> day.dayOfWeek.value in draft.weekdays
            ScheduleRepeatKind.Monthly -> day.dayOfMonth in draft.monthDays
            ScheduleRepeatKind.Cron -> cron!!.matchesDate(day.monthValue, day.dayOfMonth, day.dayOfWeek.value)
            else -> return result
        }
        if (!matches) continue
        for (h in cron?.hours?.values ?: listOf(draft.hour)) for (m in cron?.minutes?.values ?: listOf(draft.minute)) {
            val time = day.atTime(h, m, if (cron == null) draft.second else 0)
            val offset = clock.rules.getValidOffsets(time).firstOrNull() ?: continue
            val next = time.toInstant(offset)
            if (next > first) result.add(next)
            if (result.size == 3) return result
        }
    }
    return result
}

internal fun headerScheduleLabel(tasks: List<ScheduleTask>, now: ZonedDateTime, strings: L10n): String {
    val stamp = tasks.firstOrNull()?.scheduledInstant()?.let { scheduleStamp(it, now, strings) }
    val task = tasks.singleOrNull()
    if (task != null) {
        val name = task.title.ifEmpty { strings.viewScheduleUntitled }
        return if (stamp == null) strings.viewScheduleSingleLabel(name) else strings.viewScheduleSingleNextLabel(name, stamp)
    }
    return if (stamp == null) strings.viewScheduleCountLabel(tasks.size.toLong())
        else strings.viewScheduleCountNextLabel(tasks.size.toLong(), stamp)
}

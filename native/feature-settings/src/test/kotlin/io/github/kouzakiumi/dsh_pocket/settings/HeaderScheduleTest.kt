package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.time.*
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class HeaderScheduleTest {
    private val strings = L10n.forTag("zh")
    private val first = Instant.parse("2026-03-07T07:30:00Z")
    private val now = first.atZone(ZoneId.of("America/New_York"))
    private val task = ScheduleTask("first", "s", "daily", "Title", "Hello", true, JsonObject(emptyMap()),
        scheduledAt = first.toString(), time = "02:30:00", timeZone = now.zone.id)

    @Test fun soonestFirstKeepsHostOrderOnTiesAndDropsOtherSessions() {
        val rows = headerTasks(listOf(task.copy(id = "later", scheduledAt = null),
            task.copy(id = "other", sessionId = "other"), task, task.copy(id = "second"),
            task.copy(id = "off", active = false), task.copy(id = "old", scheduledAt = first.minusSeconds(2).toString()),
        ), "s")
        assertEquals(listOf("old", "first", "second", "later"), rows.map { it.id })
        assertEquals(strings.viewScheduleSingleNextLabel("Title", strings.viewScheduleToday("02:30")),
            headerScheduleLabel(listOf(task), now, strings))
    }

    @Test fun sameCalendarDaysAndRelativeBoundariesAsTheFlutterSheet() {
        assertEquals(strings.viewScheduleTomorrow("03:30"), scheduleStamp(first.plusSeconds(86400), now, strings))
        assertEquals(strings.viewScheduleDaysAhead(1), scheduleRelative(first.plusSeconds(86400), now, strings))
        assertEquals(strings.viewScheduleDue, scheduleRelative(first, now, strings))
        assertEquals(strings.viewScheduleMinutesAhead(2), scheduleRelative(first.plusSeconds(61), now, strings))
        assertEquals(strings.viewScheduleMinutesOverdue(1), scheduleRelative(first.minusSeconds(61), now, strings))
        assertEquals(1000L, scheduleRetick(first.plusSeconds(61), now))
        assertEquals(1L, scheduleRetick(first.plusSeconds(60), now))
        assertEquals(59000L, scheduleRetick(first.minusSeconds(61), now))
    }

    @Test fun futureRunsSkipMissingWallTimesAndKeepTheCommittedAnchor() {
        val afterDst = Instant.parse("2026-03-09T06:30:00Z")
        assertEquals(listOf(first, afterDst, afterDst.plusSeconds(86400)), scheduleRuns(task, now.zone))
        assertEquals(listOf(first, first.plusSeconds(120), first.plusSeconds(240)),
            scheduleRuns(task.copy(kind = "every", everySeconds = 120), now.zone))
        assertEquals(listOf(first), scheduleRuns(task.copy(kind = "rrule"), now.zone))
        assertEquals(listOf(first), scheduleRuns(task.copy(kind = "once"), now.zone))
        assertEquals(listOf(first, afterDst, afterDst.plusSeconds(86400)),
            scheduleRuns(task.copy(kind = "cron", expression = "30 2 * * *"), now.zone))
    }
}

package io.github.kouzakiumi.dsh_pocket.shell

import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class VisitDaysTest {
    private val today = LocalDate.of(2024, 3, 1)
    @Test fun todayIsPendingUntilLitAndLeapDaysCountAcrossMonths() {
        val state = VisitDays(today, setOf(today, today.minusDays(1), today.minusDays(2), today.minusDays(4)),
            false, emptyMap())
        assertEquals(3, state.displayed.size)
        assertEquals(2, state.streak)
        assertEquals(3, state.copy(lit = true).streak)
        assertEquals(4, state.copy(lit = true).displayed.size)
        assertEquals("20240229", today.minusDays(1).visitKey())
    }

    @Test fun addingATurnPreservesTheFlutterBackfillSourcesAndPrunesOldCounts() {
        val record = Json.parseToJsonElement("""{"days":{"20220323":10,"20240229":2,"20240301":4},"filled":["hostA"]}""").jsonObject
        val next = record.countTurn(today)
        assertEquals(record["filled"], next["filled"])
        assertEquals(mapOf(today.minusDays(1) to 2, today to 5), next.talkDays())
    }

    @Test fun heatmapIsAlignedToLocalFirstDayAndIsResistantToOneOutlier() {
        val range = heatRange(today, DayOfWeek.MONDAY)
        assertEquals(DayOfWeek.MONDAY, range.first().dayOfWeek)
        assertEquals(today, range.last())
        assertEquals(52 * 7 + 5, range.size)
        assertEquals(4, heatCap(List(9) { 3 } + 800))
        assertEquals(0, heatLevel(0, 4))
        assertEquals(1, heatLevel(1, 4))
        assertEquals(4, heatLevel(300, 4))
    }
}

package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import java.io.File
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ReplayTimelineTest {
    @Test fun compareEveryBeatAndTurnEndWithFlutterViewerFixture() {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/test/replay/fixtures/timeline.json") }.first { it.isFile }
        val example = Json.parseToJsonElement(file.readText()).jsonObject
        val replay = decodeShare(requireNotNull(example.str("file")), L10n.forTag("en"))
        val actual = ReplayTimeline(replay.entries)
        val expected = example.getValue("timeline").jsonObject
        val rows = expected.getValue("beats").jsonArray
        assertEquals(rows.size, actual.beats.size)
        for ((index, row) in rows.withIndex()) {
            val beat = actual.beats[index]
            assertEquals(row.jsonObject.getValue("start").jsonPrimitive.double, beat.start, 0.00001)
            assertEquals(row.jsonObject.getValue("think").jsonPrimitive.double, beat.think, 0.00001)
            assertEquals(row.jsonObject.getValue("end").jsonPrimitive.double, beat.end, 0.00001)
            assertTrue(actual.visible(beat.start) > index)
        }
        val ends = expected.getValue("turnEnds").jsonObject
        assertEquals(ends.size, actual.turnEnds.size)
        for ((index, end) in ends) assertEquals(end.jsonPrimitive.double, actual.turnEnds.getValue(index.toInt()), 0.00001)
        assertEquals(expected.getValue("duration").jsonPrimitive.double, actual.duration, 0.00001)
    }

    @Test fun scrubHalfwayThroughSupplementaryCharactersAndParallelTools() {
        assertEquals("👋", "👋👍".replayPrefix(0.5, 0.0, 1.0))
        assertEquals("", "hello".replayPrefix(0.5, 1.0, 2.0))
        val timeline = ReplayTimeline(listOf(
            ReplayEntry("turn", 0, "", duration = 6000),
            ReplayEntry("tool", 0, "", duration = 5000),
            ReplayEntry("tool", 5, "", duration = 300),
            ReplayEntry("reply", 5500, "ok", thinking = "wait", duration = 500),
        ))
        assertEquals(120.0, timeline.beats[2].start, 0.00001)
        val reply = timeline.beats.last()
        assertEquals(600.0, reply.think - reply.start, 0.00001)
        assertEquals(300.0, reply.end - reply.think, 0.00001)
        assertEquals(reply.end + 150, timeline.duration, 0.00001)
    }
}

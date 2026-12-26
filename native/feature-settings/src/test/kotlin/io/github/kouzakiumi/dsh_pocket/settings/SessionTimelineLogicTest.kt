package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatProgress
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeTimelineProjection
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SessionTimelineLogicTest {
    @Test fun newerFollowBeatsAStaleBaselineAndExplicitClearsWinTies() {
        val old = NativeTimelineProjection(3, null)
        val fresh = NativeTimelineProjection(4, json("""{"activeTreeId":"new"}"""))
        val clear = NativeTimelineProjection(4, null)
        assertSame(fresh, newestTimeline(old, fresh))
        assertSame(clear, newestTimeline(clear, fresh))
        assertSame(fresh, newestTimeline(null, fresh))
        assertNull(newestTimeline(null, null))
    }

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun tree(tasks: String) = TimelineTree(json("""{"id":"t","title":"Plan","tasks":[$tasks]}"""))

    @Test fun needsAnActualTreeAndChoosesActiveBeforeNewest() {
        assertFalse(hasTimeline(NativeChatProgress(planActive = true, planPending = true)))
        assertFalse(hasTimeline(NativeChatProgress(timeline = NativeTimelineProjection(3, null))))
        assertFalse(hasTimeline(NativeChatProgress(timeline = NativeTimelineProjection(4,
            json("""{"trees":[{"title":"no id"}],"reports":[{}]}""")))))
        val payload = json("""{"trees":[{"id":"a","title":"old"},{"id":"b","title":"recent"}],"activeTreeId":"a"}""")
        assertTrue(hasTimeline(NativeChatProgress(timeline = NativeTimelineProjection(5, payload))))
        assertEquals("a", SessionTimeline(payload).shown?.id)
        assertEquals("b", SessionTimeline(JsonObject(payload - "activeTreeId")).shown?.id)
    }

    @Test fun groupsKeepTheirParentShareAndRetiredTasksNeverCount() {
        val tree = tree("""
            {"id":"a","title":"done","status":"done","timeShare":3,"done":[0,1]},
            {"id":"b","title":"group","status":"active","timeShare":1,"done":[0,1]},
            {"id":"c","parent":"b","title":"half","status":"active","done":[1,2]},
            {"id":"d","parent":"b","title":"blocked","status":"blocked","done":[0,1]},
            {"id":"e","title":"gone","status":"retired","timeShare":20,"done":[0,1]}
        """)
        val root = tree.measures.getValue(null)
        assertEquals(0.25, tree.measures.getValue("b").progress, 1e-9)
        assertEquals(0.8125, root.progress, 1e-9)
        assertEquals("active", root.status)
        assertEquals(listOf("c"), tree.working.map { it.id })
        assertArrayEquals(intArrayOf(1, 1, 0, 1), root.leaves)
        assertArrayEquals(doubleArrayOf(0.8125, 0.0625, 0.0, 0.125), root.parts, 1e-9)
        assertEquals(listOf("a", "b"), tree.visible(setOf("b")).map { it.task.id })
        assertEquals(81, timelinePercent(root.progress))
    }

    @Test fun malformedCyclesAndLargeWeightsNeverRecurseOrShowFalseCompletion() {
        val tree = tree("""
            {"id":"a","title":"done","status":"done","timeShare":1e308,"done":[0,1]},
            {"id":"b","title":"almost","status":"active","timeShare":1e308,"done":[1,1]},
            {"id":"x","parent":"y","title":"cycle","status":"active","done":[0,1]},
            {"id":"y","parent":"x","title":"cycle","status":"active","done":[0,1]},
            {"id":"bad","title":"bad","status":"pending","done":[1,0]}
        """)
        assertEquals(2, tree.rows.size)
        val root = tree.measures.getValue(null)
        assertEquals(99, timelinePercent(root.progress))
        assertEquals(1.0, root.parts.sum(), 1e-9)
        assertEquals(1, timelinePercent(0.001))
        assertEquals(100, timelinePercent(tree.measures.getValue("a").progress))
    }

    @Test fun reportsNestAndExcludeIdlePeriodsButKeepActualWorkAndDiscussion() {
        val view = SessionTimeline(json("""
            {"trees":[{"id":"t","title":"Rollup","tasks":[
              {"id":"a","title":"step","status":"done","done":[1,1],"note":"latest",
                "history":[{"at":5000,"status":"active","note":"first","progress":0.3},
                           {"at":4500000,"status":"done","progress":1,"previousProgress":0.3}]}]}],
             "reports":[
              {"id":"outer","level":1,"start":4000000,"end":5500000,"summary":{"progress":["done"," "],
                  "userActions":["review"]},"children":["inner"],"policy":"[900000,4]","ranges":[[4100000,4200000],[4400000,4600000]]},
              {"id":"inner","level":0,"start":4450000,"end":4700000,"summary":{},"workMs":500,"source":"no-activity"},
              {"id":"idle","level":0,"start":4700001,"end":4800000,"summary":{},"source":"no-activity"}],
             "annotations":[{"id":"n","target":{"kind":"task","tree":"t","task":"a"},"text":"why?","createdAt":4400000,
               "reply":{"text":"done","createdAt":4550000}},{"id":"bad","target":{"kind":"nope"},"createdAt":1,"text":"x"}]}
        """))
        val journal = view.chronicle
        val outer = view.reports.first()
        assertEquals(3_600_000L, outer.periodMs)
        assertEquals(4_400_000L..4_600_000L, outer.window)
        assertEquals(200_000L, outer.workedMs)
        assertEquals(listOf("done"), outer.progress)
        assertEquals(listOf("inner"), journal.children(outer).map { it.id })
        assertEquals(2, view.reports.size)
        assertEquals(1, journal.entries.getValue(TimelineFilter.Reports).size)
        assertEquals(2, journal.entries.getValue(TimelineFilter.Updates).size)
        assertEquals(1, journal.entries.getValue(TimelineFilter.Discussions).size)
        val all = journal.entries.getValue(TimelineFilter.All)
        assertEquals(3, all.size)
        assertEquals("outer", all[0].report?.id)
        assertEquals("latest", all[0].edits.single().note)
        assertEquals("done", all[1].note?.reply)
        assertEquals("first", all[2].edits.single().note)
        assertEquals(listOf(0L, 4_395_000L, 0L), journal.gaps(all))
        assertEquals(listOf("outer", "inner"), journal.related(view.shown!!.tasks.single()).map { it.id })
    }

    @Test fun fallbackUsesFullPeriodAndMergesOneTaskPerBurst() {
        val view = SessionTimeline(json("""
          {"trees":[{"id":"t","title":"Burst","tasks":[{"id":"a","status":"active","title":"edit",
              "done":[4,5],"note":"future","history":[{"at":9000,"progress":0.2,"note":"old"},
              {"at":11000,"progress":0.4},{"at":5000000,"progress":0.8,"note":"future"}]}]}],
           "reports":[{"id":"r","start":1,"end":1000000,"level":0,"ranges":[[600000,700000]],"summary":{},"policy":"invalid"}]}
        """))
        val report = view.reports.single()
        assertNull(report.periodMs)
        val all = view.chronicle.entries.getValue(TimelineFilter.All)
        assertEquals(2, all.size)
        assertEquals(0.4, all.last().edits.single().after, 0.0)
        assertEquals("", all.last().edits.single().note)
        val updates = view.chronicle.entries.getValue(TimelineFilter.Updates)
        assertEquals(2, updates.size)
        assertEquals("old", updates.last().edits.single().note)
    }
}

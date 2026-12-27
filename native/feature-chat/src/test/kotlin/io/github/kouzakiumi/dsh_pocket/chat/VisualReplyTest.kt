package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiReplyChoice
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiReplyForm
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiReplyOther
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiBytesLimit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewUiEmptyCode
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class VisualReplyTest {
    @Test fun invalidCardCorrectionContainsOnlyTheSafeIssueAndExcludesForeignDialects() {
        val strings = L10n.forTag("en")
        val secret = "untrusted-input"
        val text = requireNotNull(visualRepairPrompt("""{"private":"$secret","broken":""", strings))
        assertFalse(secret in text)
        assertTrue(strings.viewUiEmptyCode in requireNotNull(visualRepairPrompt("   ", strings)))
        assertTrue(strings.viewUiBytesLimit(18_000, 16_384) in requireNotNull(visualRepairPrompt("文".repeat(6000), strings)))
        assertNull(visualRepairPrompt("""{"items":[{"type":"stat"}]}""", strings))
        assertNull(visualRepairPrompt("""[{"type":"card"}]""", strings))
        assertNull(visualRepairPrompt("""{"type":"chart","data":[]}""", strings))
        assertNull(visualRepairPrompt("""{"type":"row","items":[]}""", strings))
        assertNull(visualRepairPrompt("""{"type":"text","content":"$secret"}""", strings))
        assertNull(visualRepairPrompt("""{"type":"card","body":"${"x".repeat(CARD_BYTES)}"}""", strings))
        assertNotNull(visualRepairPrompt("""{"v":2,"type":"tabs"}""", strings))
    }

    @Test fun cardCsvQuotesCellsAndNeverPastesAnExecutableFormula() {
        val table = visualTable(listOf("Label", "@value"), emptyList(), listOf(
            listOf("a,b", "-1,200"), listOf("=cmd()", "+3.20e-5%"), listOf("line\n\"two\"", "-text"),
        ))
        assertEquals("Label,'@value\n\"a,b\",\"-1,200\"\n'=cmd(),+3.20e-5%\n\"line\n\"\"two\"\"\",'-text",
            visualCsv(table, L10n.forTag("en")))
        val chart = ReplyPart.Chart("line", listOf("A", "B", "C"),
            listOf(ReplyPart.Series("Rate", listOf(2.0, 0.0, -0.00056), setOf(1))), "%", null)
        assertEquals(",Rate\nA,2\nB,\nC,-5.6E-4", visualCsv(chart, L10n.forTag("en")))
        assertNull(visualCsv(ReplyPart.Note("hello", null), L10n.forTag("en")))
    }

    @Test fun liveSectionsShareInputValuesButNeverAcquirePluginActions() {
        val raw = """{"v":2,"type":"form","label":"Plan","children":[
            {"type":"tabs","items":[
              {"label":"Budget","children":[{"type":"stepper","bind":"cost","value":35,"label":"Cost"}]},
              {"label":"Summary","children":[{"type":"progress","value":{"=":"cost"},"shape":"ring"},
                {"type":"keyValue","items":{"Total":{"$":"data.cost"}}}]}
            ]},
            {"type":"collapsible","label":"More","children":[
              {"type":"grid","columns":2,"children":[{"type":"badge","text":"Hi"},{"type":"tag","text":"v2"}]},
              {"type":"divider"},{"type":"spacer","size":"L"},{"type":"codeBlock","code":"a()"}
            ]}
        ]}"""
        val block = MarkdownBlock.CodeBlock("dsh-ui", raw)
        val edited = Json.parseToJsonElement("""{"data.cost":45}""").jsonObject
        val card = parseVisualReply(block, changes = edited)!!
        val form = card.body as ReplyForm
        val tabs = form.children[0] as ReplyLayout
        assertEquals(listOf("Budget", "Summary"), tabs.labels)
        val summary = tabs.items.last() as ReplyPart.Group
        assertEquals(JsonPrimitive(45), (summary.items.first() as ReplyDisplay).raw["value"])
        assertEquals("Cost", form.fields.single().label)
        assertEquals("Submit: Cost=45", form.submission(card.live!!.data, L10n.forTag("en")))
        assertNull(parseVisualReply(block, model = false))
        for (unsupported in listOf("actions", "image", "avatar", "gallery", "emptyState")) {
            assertNull(parseVisualReply(block.copy(code = raw.replace("\"divider\"", "\"$unsupported\""))))
        }
        assertNull(parseVisualReply(block.copy(code = raw.replace("\"progress\"", "\"progress\",\"action\":\"send\""))))
    }

    @Test fun onlyTemplateChildrenMayBecomeControlsAndSectionsRespectTheirOwnBudgets() {
        val raw = """{"type":"stack","data":{"nodes":[{"type":"confirm"}]},"children":{"$":"data.nodes"}}"""
        val block = MarkdownBlock.CodeBlock("dsh-ui", raw)
        assertNull(parseVisualReply(block))
        val entries = (1..10).joinToString(",") { """{"label":"Step $it","children":[]}""" }
        fun layout(kind: String) = parseVisualReply(block.copy(code =
            """{"type":"$kind","items":[$entries]}"""))!!.body as ReplyLayout
        for (kind in listOf("tabs", "accordion", "carousel")) {
            assertEquals(8, layout(kind).items.size)
            assertEquals(2, layout(kind).hidden)
        }
        assertEquals(10, layout("timeline").items.size)
    }

    @Test fun commentsAndTrailingCommasPreserveStringContentAndOriginalLimits() {
        val raw = """{
            // orphan brackets here are not structure ]}} " [[
            "type":"stack", /* title */
            "children":{"item":{"item":[
              {"type":"text","text":"comma, // https://h/ /*keep*/ \"x\"",},
              {"type":"options","multi":"true","options":{"item":[" A ", "", "A", {"label":"B"},]}},
            ]}},}"""
        fun parse(text: String, model: Boolean = true) = parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", text), model)
        val group = parse(raw)!!.body as ReplyPart.Group
        assertEquals("comma, // https://h/ /*keep*/ \"x\"", (group.items.first() as ReplyPart.Note).text)
        val choices = group.items.last() as ReplyPart.Options
        assertEquals(listOf("A", "B"), choices.choices.map { it.label })
        assertTrue(choices.multi)
        assertNull(parse(raw, model = false))
        assertNull(parse(raw + "/* unfinished"))
        assertNull(parse("/*" + "字".repeat(6000) + "*/" + raw))
        assertNull(parse("/*}}}}*/" + "[".repeat(19) + raw + "]".repeat(19)))
        assertNull(parse("""{"type":"confirm",/* comment */"action":"start",}"""))
    }

    @Test fun metricNumbersAndBooleanLabelsKeepLanguageAndExplicitFormulaDigits() {
        fun metric(value: String) = parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui",
            """{"type":"metric","label":"number","value":$value}"""))?.body as? ReplyPart.Metric
        assertEquals("41,800", metric("41800")!!.value)
        assertEquals("41,800", metric("\"41800\"")!!.value)
        assertEquals("2024", metric("2024")!!.value)
        assertEquals("0.13", metric("0.126")!!.value)
        assertEquals("2.50", metric("""{"=":"5/2","digits":2}""")!!.value)
        assertEquals("是", metric("true")!!.shown(L10n.forTag("zh")))
        assertNull(metric("1e400"))
    }

    @Test fun comparisonMapsStepAliasesAndCalloutsShareTheSavedCardShapeAndLimits() {
        val raw = """[{"type":"compare","items":[
            {"title":"Plan A","badge":"Top","rows":{"Cost":"10","Days":"4"}},
            {"title":"Plan B","rows":[["Cost","20"],{"name":"Days","value":"3"},"bad"]},
            {"rows":[]},{"title":"Plan C"},{"title":"Plan D"},{"title":"Plan E"}]},
            {"type":"steps","items":[{"label":"A","status":"completed"},{"title":"B","status":"running"},
              {"label":"C","status":"blocked"},"D"]},{"type":"callout","tone":"tip","text":"**note**"}]"""
        val group = parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", raw))!!.body as ReplyPart.Group
        val comparison = group.items[0] as ReplyPart.Group
        assertEquals(1, comparison.hidden)
        assertEquals(4, comparison.items.size)
        assertEquals(listOf("10", "4"), (comparison.items[0] as ReplyPart.Rows).items.map { it.value })
        assertEquals(listOf("20", "3"), (comparison.items[1] as ReplyPart.Rows).items.map { it.value })
        assertEquals(1, compareColumns(2, 240f))
        assertEquals(2, compareColumns(4, 320f))
        assertEquals(1, compareColumns(3, 320f))
        assertEquals(3, compareColumns(3, 600f))
        assertEquals(listOf("done", "current", "failed", "todo"), (group.items[1] as ReplyPart.Rows).items.map { it.status })
        assertEquals("good", (group.items[2] as ReplyPart.Note).tone)
        val plugin = pluginVisual(Json.parseToJsonElement("""{"type":"callout","text":"**note**"}""").jsonObject)
        assertTrue((plugin as ReplyPart.Note).restricted)
    }

    @Test fun theFirstLaterUserTextWinsEvenAcrossAssistantStepsAndHistoryPrepending() {
        val view = AssistantChatItem("a1", "view", "", seq = 1)
        val later = AssistantChatItem("a2", "summary", "", seq = 2)
        val pending = AssistantChatItem("d3", "busy", "", streaming = true)
        val answer = UserChatItem(3, 0, "[dsh-ui reply] Pick\nSelect: A、B\nOther: E", emptyList(), emptyList())
        val next = UserChatItem(4, 0, "ordinary", emptyList(), emptyList())
        val items = listOf(view, later, answer, next)
        val history = VisualReplyHistory(items, running = true)
        val received = history[0] as VisualInteraction.Posted
        assertEquals(PostedAnswer(ReplyKind.Choice, "Pick", "A、B", "E"), received.reply)
        assertEquals(received, history[1])
        assertEquals(received, VisualReplyHistory(listOf(next) + items, false)[1])
        assertEquals(VisualInteraction.Expired, VisualReplyHistory(listOf(view, next, answer), false)[0])
        assertEquals(VisualInteraction.Expired, VisualReplyHistory(listOf(view, later), false)[0])
        assertEquals(VisualInteraction.Ready, VisualReplyHistory(listOf(view, later), false)[1])
        assertEquals(VisualInteraction.Running, VisualReplyHistory(listOf(pending), false)[0])
        assertEquals(VisualInteraction.Running, VisualReplyHistory(listOf(view), true)[0])
    }

    @Test fun restoredChoicesMatchVisibleLabelsAndTitleWithoutReplayingActionsAcrossLocales() {
        val block = MarkdownBlock.CodeBlock("dsh-ui", """{"type":"options","title":"Pick","options":["A、B","C"],
            "multi":true,"freetext":true}""")
        val card = parseVisualReply(block)!!
        for (locale in L10nLocale.entries) {
            val s = L10n.of(locale)
            val posted = card.answer(s.viewUiReplyChoice("A、B"), s.viewUiReplyOther("Green"))
            val mode = VisualInteraction.Posted(parsePostedAnswer(posted)!!)
            val matched = mode.forCard(card) as VisualInteraction.Answered
            assertEquals(setOf(0), matched.selected)
            assertEquals("Green", matched.typed)
            assertEquals(VisualInteraction.Expired, mode.forCard(card.copy(title = "Another card")))
            assertEquals(ReplyKind.Form, parsePostedAnswer(card.answer(s.viewUiReplyForm("a=1")))!!.kind)
            assertEquals(VisualInteraction.Expired, mode.copy(reply = mode.reply.copy(value = "X", typed = null)).forCard(card))
        }
    }

    @Test fun fineStepsRetainEveryDigitAndDoNotSnapOffGridValues() {
        assertEquals("0.00000000101", liveNumber(1.01e-9))
        assertEquals("100.25", liveNumber(100.25))
        assertEquals("1,001.1", liveNumber(1001.1))
        assertEquals("0.3", liveNumber(0.1 + 0.2))
        val block = MarkdownBlock.CodeBlock("dsh-ui", """{"type":"stepper","label":"x","min":0,"max":100,
            "step":10,"value":6,"unit":"kg"}""")
        val card = parseVisualReply(block)!!
        val input = card.body as ReplyInput
        val next = input.node.liveValue(JsonPrimitive(input.value.panelNumber() + input.node.step))
        assertEquals(16.0, next.panelNumber(), 0.0)
        assertEquals("6 kg", input.shown(card.live!!.data, L10n.forTag("en")))
    }

    @Test fun quizGradingKeepsOriginalIndicesAndFullTextEvenWhenDisplayOptionsAreClipped() {
        fun quiz(data: String) = parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", data))?.body as? ReplyPart.Options
        val long = "x".repeat(250)
        val raw = """{"type":"quiz","text":"Q","options":["A","","B","$long"],"answers":[2,"$long"]}"""
        val parsed = quiz(raw)!!
        assertTrue(parsed.multi)
        assertEquals(setOf(1, 2), parsed.answer)
        assertEquals("B", parsed.choices[1].label)
        assertEquals("x".repeat(200) + "…", parsed.choices[2].label)
        assertNull(quiz("""{"type":"quiz","question":"Q","options":["A","B","C","D","E","F","G","H","I"],"answer":[0,8]}"""))
        assertNull(quiz("""{"type":"quiz","question":"Q","options":["A",{"label":"B","action":"send"}],"answer":1}"""))
    }

    @Test fun localFormReplyUsesVisibleLabelsAndFormattedValuesAndSkipsReadOnlyFields() {
        val s = L10n.forTag("zh")
        val block = MarkdownBlock.CodeBlock("dsh-ui", """{"v":2,"type":"form","title":"旅行偏好","submitLabel":"生成行程",
          "children":[{"type":"segmented","label":"节奏","bind":"pace","value":"easy",
            "options":[{"label":"悠闲","value":"easy"},{"label":"紧凑","value":"tight"}]},
            {"type":"stepper","label":"天数","bind":"days","value":3,"min":1,"max":9,"unit":"天"},
            {"type":"toggle","label":"带小孩","bind":"kids"},
            {"type":"textField","label":"Hidden","readOnly":true,"value":"not an answer"}]}""")
        val changes = Json.parseToJsonElement("""{"data.days":4,"data.pace":"tight"}""").jsonObject
        val card = parseVisualReply(block, changes = changes)!!
        val form = card.body as ReplyForm
        val data = card.live!!.data
        assertTrue(form.fields.all { it.node.validate(it.value, data, s) == null })
        val answer = card.answer(form.submission(data, s))
        assertEquals("[dsh-ui reply] 旅行偏好\n提交：节奏=紧凑；天数=4 天；带小孩=否", answer)
        assertEquals("已提交：节奏=紧凑；天数=4 天；带小孩=否", visualReplyChip(answer, s))
        assertNull(parseVisualReply(block, model = false))
    }

    @Test fun localEditsRefreshDerivedValuesAndPlotsWhileRejectingOpaqueInputsAndDuplicateDestinations() {
        val block = MarkdownBlock.CodeBlock("dsh-ui", """{"type":"stack","data":{"price":5000},"calc":{"total":"price*qty"},
            "children":[{"type":"metric","label":"Total","value":{"=":"total","prefix":"¥","digits":0}},
              {"type":"stepper","label":"Qty","bind":"qty","value":2,"min":1,"max":9},
              {"type":"plot","fn":"qty*x"}]}""")
        fun changed(n: Int) = parseVisualReply(block,
            changes = Json.parseToJsonElement("""{"data.qty":$n}""").jsonObject)!!.body as ReplyPart.Group
        assertEquals("¥10,000", (changed(2).items.first() as ReplyPart.Metric).value)
        assertEquals("¥15,000", (changed(3).items.first() as ReplyPart.Metric).value)
        assertEquals(6.0, (changed(3).items.last() as ReplyPlot).curves.first().at(2.0)!!, 0.0)
        fun part(json: String) = parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", json))
        assertNull(part("""{"type":"textField","label":"Password","password":true}"""))
        assertNull(part("""{"type":"toggle","label":"Go","onChange":{"action":"send"}}"""))
        assertNull(part("""{"type":"slider","label":"A","bind":"a.__proto__"}"""))
        assertNull(part("""{"type":"stack","children":[{"type":"toggle","label":"A","bind":"a"},
            {"type":"toggle","label":"B","bind":"a.b"}]}"""))
        assertNull(part("""{"type":"date","label":"A","minDate":"2026-01-01","maxDate":"2000-01-01"}"""))
        assertNull(part("""{"type":"slider","label":"A","step":0}"""))
    }

    private fun graph(content: String) = parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", content))!!.body as ReplyGraph

    @Test fun stackedBarsKeepPositiveAndNegativeBaselinesIndependentFromTheRightAxis() {
        val raw = """{"type":"chart","kind":"stacked","categories":["A","B"],"unit":"kWh","unitRight":"%",
            "series":[{"values":[1,-2]},{"values":[5,-6]},{"kind":"line","axis":"right","values":["10%","1,000"]}]}"""
        val block = MarkdownBlock.CodeBlock("dsh-ui", raw)
        val chart = parseVisualReply(block)!!.body as ReplyPart.Chart
        assertTrue(chart.stacked)
        val geo = chart.geometry()
        assertEquals(1, geo.lanes)
        assertEquals(listOf(1.0, -2.0), geo.layers[1].baseline)
        assertEquals(listOf(6.0, -8.0), geo.layers[1].top)
        assertEquals(PlotAxis(-8.0, 6.0), geo.left)
        assertEquals(PlotAxis(0.0, 1000.0), geo.right)
        assertTrue(geo.layers.last().source.line)
        assertEquals("10%", chart.label(chart.series.last(), 0))
        assertEquals("-6kWh", chart.label(chart.series[1], 1))
        assertNull(parseVisualReply(block, model = false))
    }

    @Test fun gapsStayDistinctFromRealZeroAndAnAllRightSeriesBecomesTheOnlyAxis() {
        val raw = """{"type":"chart","kind":"line","categories":["A","B","C","D"],"rightUnit":"kg",
            "series":{"axis":"y2","values":[0,null,3]}}"""
        val chart = parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", raw))!!.body as ReplyPart.Chart
        val line = chart.series.single()
        assertFalse(line.right)
        assertEquals("kg", chart.unit)
        assertEquals("", chart.rightUnit)
        assertEquals(setOf(1, 3), line.gaps)
        assertNull(line.at(1))
        assertEquals("0kg", chart.label(line, 0))
        assertEquals("—", chart.label(line, 3))
    }

    @Test fun radarRespectsTheAxisRangeUsesClockwiseSpokesAndLimitsSeries() {
        val raw = """{"type":"chart","kind":"spider","categories":["A","B","C","D"],"min":1,"max":10,
            "series":[[1,2,3,4],[5,6,7,8],[2,3,4,5],[3,4,5,6],[4,5,6,7]]}"""
        val block = MarkdownBlock.CodeBlock("dsh-ui", raw)
        val chart = parseVisualReply(block)!!.body as ReplyPart.Chart
        assertEquals("radar", chart.kind)
        assertEquals(4, chart.series.size)
        assertTrue(chart.trimmedSeries)
        assertEquals(PlotAxis(1.0, 10.0), chart.geometry().left)
        assertEquals(0, chart.hit(50f, 0f, 100f, 100f))
        assertEquals(1, chart.hit(99f, 50f, 100f, 100f))
        assertEquals(3, chart.hit(1f, 50f, 100f, 100f))
        val short = block.copy(code = raw.replace(",\"C\",\"D\"", ""))
        assertEquals("bar", (parseVisualReply(short)!!.body as ReplyPart.Chart).kind)
        assertNull(parseVisualReply(block, model = false))
    }

    @Test fun gaugeBandsAndHeatmapRowsRespectTheOriginalProfileAndItemLimits() {
        val gauge = graph("""{"type":"chart","kind":"meter","value":175,"target":180,
            "ranges":[{"to":190,"color":"red"},{"to":120,"tone":"good"},{"to":120,"tone":"bad"}]}""")
        val dial = gauge.chart as DetailChart.Gauge
        assertEquals(200.0, dial.axis.high, 0.0)
        assertEquals(listOf(120.0 to "good", 190.0 to "bad"), dial.bands)
        assertFalse(gauge.expands())
        val rows = List(9) { List(53) { it }.joinToString(",", "[", "]") }.joinToString(",")
        val table = graph("""{"type":"chart","kind":"heatmap","data":[$rows]}""")
        val heat = table.chart as DetailChart.Heat
        assertTrue(table.expands())
        assertTrue(table.clipped)
        assertEquals(7 * 53, heat.count)
        assertEquals(heat.count - 1, heat.indexAt(1f, 1f))
        assertEquals(0, heat.indexAt(-1f, -1f))
        assertNull(pluginVisual(Json.parseToJsonElement("""{"type":"chart","kind":"gauge","value":10}""").jsonObject))
    }

    @Test fun ganttSwapsReversedDatesIncludesTheEndDayAndKeepsTinyDurationsVisible() {
        val graph = graph("""{"type":"chart","kind":"gantt","today":"2026/12/15","tasks":[
            {"name":"A","start":"2026年12月16日","end":"2026-12-14","done":"35%"},
            {"label":"B","from":"2026-12-15T12:30","days":0.000001},
            {"name":"C","start":"2026-12-16T24:00"},
            {"start":"2026-02-30"},{"start":"2026-12-01T24:01"}]}""")
        val tasks = (graph.chart as DetailChart.Gantt).tasks
        assertEquals(3, tasks.size)
        assertEquals("2026-12-14", chartDateLabel(tasks[0].from))
        assertEquals(3 * 86400L, tasks[0].to - tasks[0].from)
        assertEquals(.35, tasks[0].progress!!, .0001)
        assertEquals(60L, tasks[1].to - tasks[1].from)
        assertTrue(tasks[2].milestone)
        assertEquals("2026-12-17", chartDateLabel(tasks[2].from))
    }

    @Test fun waterfallKeepsRunningTotalsAndBoxPlotsComputeInterpolatedQuartilesAndOutliers() {
        val waterfall = graph("""{"type":"chart","kind":"waterfall","steps":[["A",10],["B",-2],
            {"name":"End","total":true}]}""").chart as DetailChart.Steps
        assertEquals(8.0, waterfall.items.last().end, 0.0)
        assertTrue(waterfall.items.last().total)
        val funnel = graph("""{"type":"chart","kind":"funnel","categories":["A","B"],"values":[100,-2]}""")
        assertEquals(0.0, (funnel.chart as DetailChart.Steps).items.last().value!!, 0.0)
        val box = graph("""{"type":"chart","kind":"boxplot","horizontal":true,"values":[0,1,2,3,100]}""")
        val row = (box.chart as DetailChart.Boxes).items.single()
        assertEquals(listOf(0.0, 1.0, 2.0, 3.0, 3.0), row.five)
        assertEquals(listOf(100.0), row.outliers)
    }

    @Test fun candlesKeepTheMostRecent250AndIncludeTheBodiesInTheirWicks() {
        val rows = List(260) { """["$it",10,11,13,14,20]""" }.joinToString(",")
        val g = graph("""{"type":"chart","kind":"kline","rise":"green","candles":[$rows]}""")
        val series = g.chart as DetailChart.Candles
        assertFalse(series.riseRed)
        assertTrue(g.clipped)
        assertEquals(250, series.count)
        assertEquals("10", series.items.first().label)
        assertEquals(14.0, series.items.first().high, 0.0)
        assertEquals(10.0, series.items.first().low, 0.0)
        assertEquals("+40%", series.change(0))
        assertTrue("Volume 20" in g.readout(0, L10n.forTag("en")))
    }

    @Test fun boundedFormulaUsesTheOriginalPrecedenceDataLimitsAndLazyConditionals() {
        val data = Json.parseToJsonElement("""{"qty":"4","items":[{"price":5}],"ready":true}""")
        fun evaluate(text: String) = VisualFormula.compile(text, data)?.at(3.0)
        assertEquals(-4.0, evaluate("-2^2")!!, 0.0)
        assertEquals(512.0, evaluate("2^3^2")!!, 0.0)
        assertEquals(20.0, evaluate("data.items[0].price * qty")!!, 0.0)
        assertEquals(5.0, evaluate("sin(pi/2) + ln(e) + log(1000)")!!, 1e-9)
        assertEquals(6.35, evaluate("sqrt(16)+round(2.345,2)")!!, 1e-9)
        assertEquals(9.0, evaluate("if(ready==1,x^2,1/0)")!!, 0.0)
        assertEquals(1.0, evaluate("-5%3")!!, 0.0)
        for (invalid in listOf("missing", "1/0", "sqrt(-1)", "x<2<3", "x=0", "unknown(x)", "data.open()",
            "1e900", "round(3,7)", "clamp(x,8,1)", "(".repeat(16) + "1" + ")".repeat(16), "1+".repeat(65) + "2",
            "x".repeat(257))) assertNull(invalid, evaluate(invalid))
        assertEquals("0.0", visualNumber(-.001, 1))
        assertEquals("12,345.68", visualNumber(12345.678, 2))
    }

    @Test fun plotKeepsExplicitDomainsHolesAndLimitsAndDoesNotExtendThePluginSchema() {
        val raw = """{"v":2,"type":"stack","data":{"price":5000,"qty":2},"calc":{"total":"price*qty","half":"total/2"},
            "children":[{"type":"metric","label":"Total","value":{"=":"total","prefix":"¥","digits":0}},
             {"type":"plot","x":[-2,2],"fn":[{"name":"Half","fn":"half*x","domain":[0,2]},"1/x"],
             "points":[[0,2]],"marks":[{"x":1,"y":3,"label":"P"}]}]}"""
        val group = parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", raw))!!.body as ReplyPart.Group
        assertEquals("¥10,000", (group.items.first() as ReplyPart.Metric).value)
        val plot = group.items.last() as ReplyPlot
        assertTrue(plot.expands())
        val ys = plot.curves.first().sample(plot.x)
        assertEquals(161, ys.size)
        assertNull(ys.first())
        assertEquals(10000.0, ys.last()!!, 0.0)
        assertNull(plot.curves.last().sample(plot.x)[80])
        assertEquals("P", plot.points.last().label)
        assertEquals(PlotAxis(-1.0, 1.0), plot.x.zoom(plot.x, .5, 0.0, 2.0))
        assertEquals(plot.x, plot.x.zoom(plot.x, .5, 0.0, Double.NaN))
        val flat = plotFit(listOf(1e20))
        assertTrue(flat.low < 1e20 && flat.high > 1e20)
        val many = """{"type":"plot","fn":["x","x","x","x","x"]}"""
        val limited = parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", many))!!.body as ReplyPlot
        assertEquals(4, limited.curves.size)
        assertNull(pluginVisual(Json.parseToJsonElement(many).jsonObject))
        assertNull(parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", """{"type":"plot","fn":"run()"}""")))
        assertNull(parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", """{"type":{"=":"x"},"value":0}""")))
    }

    @Test fun scatterSharesThePlotViewportButHonorsTheSharedPointBudget() {
        val raw = """{"type":"chart","kind":"bubble","series":[{"name":"A","points":[[1,2,4,"first"],
            {"x":3,"y":5,"size":9,"label":"last"}]},{"points":[[4,8]]}],"trend":true}"""
        val plot = parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", raw))!!.body as ReplyPlot
        assertTrue(plot.trend)
        assertTrue(plot.scatter)
        assertEquals(listOf(0, 0, 1), plot.points.map { it.series })
        assertEquals("last", plot.points[1].label)
        assertEquals(9.0, plot.points[1].magnitude!!, 0.0)
        assertNull(pluginVisual(Json.parseToJsonElement(raw).jsonObject))
        val many = """{"type":"chart","kind":"scatter","points":[""" + List(350) { "[0,1]" }.joinToString(",") + "]}"
        val limited = parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", many))!!.body as ReplyPlot
        assertEquals(300, limited.points.size)
        assertEquals(300L, limited.clippedPoints)
    }

    @Test fun visualCopyUsesTheFlutterSummaryForBareAndFencedCardsWithoutEatingCodeExamples() {
        val zh = L10n.of(L10nLocale.Zh)
        val value = """{"type":"stack","title":"支出","children":[{"type":"metric","label":"月均","value":"¥4,180"}]}"""
        val expected = "结论在这里。\n\n[视图] 支出：月均=¥4,180\n\n后记"
        val bare = "结论在这里。\n\n$value\n\n后记"
        val fenced = "结论在这里。\n\n```dsh-ui\n$value\n```\n\n后记"
        assertEquals(fenced, fenceBareVisualReplies(bare))
        assertEquals(expected, chatReplyPlainText(bare, zh))
        assertEquals(expected, chatReplyPlainText(fenced, zh))
        val example = "~~~~markdown\n~~~dsh-ui\n$value\n~~~\n~~~~\n~~~json\n$value\n~~~"
        assertEquals(example, chatReplyPlainText(example, zh))
        assertEquals(example, fenceBareVisualReplies(example))
        assertEquals("前文\n[视图]（格式有误，未能显示）", chatReplyPlainText("前文\n~~~dsh-ui\n{\"type\":\"te", zh))
        assertEquals("prefix $value\n$value suffix", fenceBareVisualReplies("prefix $value\n$value suffix"))
        val partial = value.dropLast(1)
        assertEquals(partial, fenceBareVisualReplies(partial))
    }

    @Test fun quotedAppTitlesAndValidMultilineCardsDoNotIncludeTheirImplementation() {
        val en = L10n.forTag("en")
        val app = "> > ~~~dsh-app demo\n> > <TITLE>  <b>Clock</b>   app</TITLE>\n> > <script>run()</script>\n> > ~~~\nMore"
        assertEquals("> > [Mini app] Clock app\nMore", chatReplyPlainText(app, en))
        assertEquals("[Mini app] Mini app", chatReplyPlainText("~~~dsh-app\n<title>missing end", en))
        val body = "{\n\"type\":\"text\",\n\"text\":\"} inside a string\"\n}"
        assertEquals("[View] Text: } inside a string", chatReplyPlainText(body, en))
        assertEquals("[View] Chart: A=3,800 USD, B=4,100 USD", chatReplyPlainText(
            """{"type":"chart","kind":"bar","unit":"USD","categories":["A","B"],"series":[{"values":[3800,4100]}]}""", en))
    }

    @Test fun onlyRoomyTablesAndNonDonutChartsGetTheFullscreenKey() {
        fun table(n: Int, m: Int) = visualTable(List(n) { "Column $it" }, emptyList(), List(m) { listOf("1") })
        assertFalse(table(3, 6).expands())
        assertTrue(table(3, 7).expands())
        assertTrue(table(4, 6).expands())
        val data = ReplyPart.Chart("donut", listOf("Jan"), listOf(ReplyPart.Series(null, listOf(2.0))), "", null)
        assertFalse(data.expands())
        assertTrue(data.copy(kind = "line").expands())
        val trimmed = table(9, 51)
        assertTrue(trimmed.trimmedRows && trimmed.trimmedColumns)
        assertEquals(8, trimmed.columns.size)
        assertEquals(50, trimmed.rows.size)
    }

    @Test fun tableFillsMissingCellsHonoursAlignmentAndRejectsActionsInValues() {
        val text = """{"v":2,"type":"table","columns":["Name","Price",{"label":"Count","align":"start"}],"rows":[["A","¥5,000",3],["B","12.5%"]]}"""
        val block = MarkdownBlock.CodeBlock("dsh-ui", text)
        val table = requireNotNull(parseVisualReply(block)).body as ReplyPart.Table
        assertEquals(setOf(1), table.right)
        assertEquals(listOf("B", "12.5%", ""), table.rows.last())
        assertNull(parseVisualReply(block.copy(code = text.replace("\"A\"", """{"action":"open"}"""))))
    }

    @Test fun optionalFreeTextIsASeparateVisibleReplyLineAndCannotSupplyAnAction() {
        val json = """{"type":"options","title":"选一个","options":["北京","上海"],"freetext":"其他城市"}"""
        val block = MarkdownBlock.CodeBlock("dsh-ui", json)
        val card = requireNotNull(parseVisualReply(block))
        assertEquals("其他城市", (card.body as ReplyPart.Options).freeText)
        assertEquals("[dsh-ui reply] 选一个\n选择：北京\n其他：杭州 下周",
            card.answer("选择：北京", "其他：杭州\n下周"))
        assertEquals("[dsh-ui reply] 选一个\n其他：杭州", card.answer("", "其他：杭州"))
        assertNull(parseVisualReply(block.copy(code = json.replace("\"其他城市\"", """{"action":"send"}"""))))
    }

    @Test fun countdownDatesCountLocalCalendarDaysEvenThroughClockChanges() {
        val zone = ZoneId.of("America/New_York")
        val from = visualTimerDate("2026-03-07 12:30", zone)
        val to = visualTimerDate("2026-03-08T12:31:05", zone)
        assertEquals(1L to 65_000L, visualCalendarSpan(from, to, zone))
        assertEquals("00:00", visualClockText(999))
        assertEquals("1:05:09", visualClockText(3_909_999))
        assertEquals(visualTimerDate("2026-03-08T16:31:05Z"), to)
    }

    @Test fun countdownStopwatchAndChecklistRemainBoundedAndLocal() {
        fun part(value: String) = parseVisualReply(MarkdownBlock.CodeBlock("dsh-ui", value))?.body
        assertEquals(ReplyPart.Timer(null), part("""{"type":"timer"}"""))
        assertEquals(ReplyPart.Timer(null, 90), part("""{"type":"timer","minutes":1.5}"""))
        assertEquals(ReplyPart.Timer(null, 86400), part("""{"type":"timer","duration":1e30}"""))
        assertNull(part("""{"type":"timer","minutes":0}"""))
        assertNull(part("""{"type":"countdown","until":"no date"}"""))
        assertNull(part("""{"type":"timer","seconds":20,"action":"run"}"""))
        val list = part("""{"type":"checklist","items":["one",{"text":"two","checked":true}]}""") as ReplyPart.Checklist
        assertEquals(setOf(1), list.checked)
        assertNull(part("""{"type":"checklist","items":[{"text":"two","action":"send"}]}"""))
    }

    @Test fun pluginVisualOnlyAcceptsStaticLeavesWithoutChatSideEffects() {
        fun part(raw: String) = pluginVisual(Json.parseToJsonElement(raw).jsonObject)
        assertTrue(part("""{"type":"chart","kind":"line","categories":["A","B"],"series":[{"values":[1,2]}]}""")
            is ReplyPart.Chart)
        assertTrue(part("""{"type":"steps","items":["one","two"]}""") is ReplyPart.Rows)
        assertNull(part("""{"type":"confirm","id":"send"}"""))
        assertNull(part("""{"type":"stack","children":[{"type":"confirm","id":"send"}]}"""))
        assertNull(part("""{"type":"options","options":["send"]}"""))
    }

    @Test fun guestExampleUsesTheClosedMarkdownFenceAndUnsupportedCardsRemainCode() {
        // Same fixed card as the Android guest instructions.
        val json = """{"type":"stack","title":"近 4 个月支出","children":[{"type":"metric","label":"月均","value":"¥4,180"},{"type":"chart","kind":"bar","categories":["5月","6月","7月","8月"],"series":[{"values":[3800,4100,4520,4300]}],"unit":"元"}]}"""
        val block = ChatMarkdownParser.parse("~~~dsh-ui\n$json\n~~~").blocks.single() as MarkdownBlock.CodeBlock
        val group = requireNotNull(parseVisualReply(block)).body as ReplyPart.Group
        assertEquals("¥4,180", (group.items.first() as ReplyPart.Metric).value)
        assertEquals(4520.0, (group.items.last() as ReplyPart.Chart).series.single().values[2], 0.0)
        assertNull(parseVisualReply(block.copy(closed = false)))
        assertNull(parseVisualReply(block.copy(language = "json")))
        val short = parseVisualReply(block.copy(code = json.replace("4520,", "")))!!.body as ReplyPart.Group
        val line = (short.items.last() as ReplyPart.Chart).series.single()
        assertEquals(4300.0, line.at(2)!!, 0.0)
        assertNull(line.at(3))
        assertNull(parseVisualReply(block.copy(code = json.replace("4520", """{"action":"send"}"""))))
        assertNull(parseVisualReply(block.copy(code = json.replace("3800,4100,4520,4300", "null,null,null,null"))))
        assertNull(parseVisualReply(block.copy(code = json + " ".repeat(16_384))))
        assertNull(parseVisualReply(block.copy(code = """{"type":"options","options":[{"label":"A","action":"run"}]}""")))
    }

    @Test fun visibleAnswerOnlyAppendsToAnEditableDraftForTheCurrentReply() {
        val block = MarkdownBlock.CodeBlock("dsh-ui",
            """{"type":"options","title":"选一个方案","id":"private","options":[{"label":"方案 A"}]}""")
        val card = requireNotNull(parseVisualReply(block))
        val label = (card.body as ReplyPart.Options).choices.single().label
        val answer = card.answer(L10n.of(L10nLocale.Zh).viewUiReplyChoice(label))
        assertEquals("[dsh-ui reply] 选一个方案\n选择：方案 A", answer)
        assertEquals("draft\n\n$answer", appendVisualAnswer("draft", answer))
        assertNull(appendVisualAnswer("/new", answer))
        val item = AssistantChatItem("a1", block.code, "", seq = 1)
        val state = ChatScreenState(items = listOf(item))
        assertSame(item, state.answerableReply())
        assertNull(state.copy(running = true).answerableReply())
        assertNull(state.copy(items = listOf(item, AssistantChatItem("d2", "…", "", streaming = true))).answerableReply())
    }
}

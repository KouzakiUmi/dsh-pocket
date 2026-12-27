package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.*
import kotlinx.serialization.json.*

/** The additional 2.3.25 chart kinds are available only to model cards. */
internal class ReplyGraph(
    val chart: DetailChart, val unit: String, val caption: String?, val clipped: Boolean,
) : ReplyPart

internal sealed interface DetailChart {
    val count: Int
    class Gauge(val value: Double, val axis: PlotAxis, val label: String?, val target: Double?,
                val bands: List<Pair<Double, String>>) : DetailChart {
        override val count = 1
    }
    class Heat(val columns: List<String>, val rows: List<String>, val values: List<Double?>, val axis: PlotAxis) : DetailChart {
        override val count = values.size
        fun label(index: Int) = rows[index / columns.size] + " · " + columns[index % columns.size]
    }
    class Gantt(val tasks: List<ChartTask>, val today: Long?) : DetailChart {
        override val count = tasks.size
        val start = tasks.minOf { it.from }
        val end = tasks.maxOf { it.to }
    }
    class Steps(val items: List<ChartStep>, val funnel: Boolean) : DetailChart {
        override val count = items.size
    }
    class Boxes(val items: List<ChartBox>, val horizontal: Boolean) : DetailChart {
        override val count = items.size
    }
    class Candles(val items: List<ChartCandle>, val riseRed: Boolean) : DetailChart {
        override val count = items.size
        fun change(index: Int): String {
            val base = items.getOrNull(index - 1)?.close ?: items.first().open
            val value = (items[index].close - base) / abs(base) * 100
            if (!value.isFinite()) return "—"
            return (if (value > 0) "+" else "") + visualNumber(value) + "%"
        }
    }
}

internal class ChartTask(
    val name: String, val from: Long, val to: Long, val group: String?, val progress: Double?, val milestone: Boolean,
    val inclusiveDate: Boolean,
)
internal class ChartStep(val name: String, val value: Double?, val total: Boolean, val start: Double, val end: Double)
internal class ChartBox(val name: String, val five: List<Double>, val outliers: List<Double>)
internal class ChartCandle(
    val label: String, val open: Double, val high: Double, val low: Double, val close: Double, val volume: Double?,
)

internal fun JsonObject.firstValue(vararg keys: String) = keys.firstNotNullOfOrNull { get(it)?.takeUnless { v -> v == JsonNull } }
internal fun JsonElement?.chartNumber() = (this as? JsonPrimitive)?.contentOrNull?.trim()?.removeSuffix("%")
    ?.replace(",", "")?.replace("_", "")?.toDoubleOrNull()?.takeIf { it.isFinite() && abs(it) <= 1e15 }
internal fun JsonElement?.chartFlag() = (this as? JsonPrimitive)?.booleanOrNull == true
internal fun JsonElement?.chartWords(length: Int = 40) = panelText(length)?.trim()?.takeIf {
    it.isNotEmpty() && it.none { c -> c.isISOControl() || c.category == CharCategory.FORMAT }
}

private val datePattern = Regex(
    """\s*(\d{4})\s*[-/.年]\s*(\d{1,2})\s*[-/.月]\s*(\d{1,2})\s*日?(?:(?:\s+|T)(\d{1,2})[:：](\d{2})(?::(\d{2})(?:\.\d+)?)?)?\s*(?:Z|[+-]\d{2}:?\d{2})?\s*""",
)

private fun chartDate(input: JsonElement?): Pair<Long, Boolean>? {
    val match = datePattern.matchEntire(input.panelText(64) ?: return null) ?: return null
    fun n(i: Int) = match.groupValues[i].toIntOrNull() ?: 0
    val day = runCatching { LocalDate.of(n(1), n(2), n(3)) }.getOrNull() ?: return null
    if (n(4) > 24 || n(5) > 59 || n(6) > 59 || n(4) == 24 && n(5) + n(6) > 0) return null
    return (day.toEpochDay() * 86400 + n(4) * 3600 + n(5) * 60 + n(6)) to (match.groups[4] != null)
}

internal fun chartDateLabel(seconds: Long): String {
    val day = LocalDateTime.ofEpochSecond(seconds, 0, ZoneOffset.UTC)
    return if (seconds % 86400 == 0L) day.toLocalDate().toString() else day.toString().replace('T', ' ')
}

private fun parseTask(raw: JsonObject): ChartTask? {
    val (start, timed) = chartDate(raw.firstValue("start", "from", "begin", "date")) ?: return null
    val finish = chartDate(raw.firstValue("end", "to", "finish", "due"))
    val days = raw.firstValue("days", "duration").chartNumber()?.takeIf { it > 0.0 }
    var from = start
    var inclusive = false
    val to = if (finish != null) {
        if (finish.first < (if (finish.second) start else Math.floorDiv(start, 86400L) * 86400L)) {
            from = finish.first
            inclusive = !timed
            start + if (timed) 0L else 86400L
        } else {
            inclusive = !finish.second
            finish.first + if (finish.second) 0L else 86400L
        }
    } else if (days != null) {
        val minutes = max(1L, (days.coerceAtMost(36500.0) * 1440).roundToLong())
        inclusive = !timed && minutes % 1440L == 0L
        start + minutes * 60
    } else null
    val milestone = to == null || raw["milestone"].chartFlag()
    val amount = raw.firstValue("progress", "done", "percent")
    val progress = amount.chartNumber()?.let { if (it > 1.0 || amount.panelText()?.endsWith('%') == true) it / 100 else it }
    return ChartTask(raw.firstValue("name", "label", "title", "task").chartWords().orEmpty(),
        from, if (milestone) from else requireNotNull(to), raw.firstValue("group", "phase", "stage", "category").chartWords(24),
        if (milestone) null else progress?.coerceIn(0.0, 1.0), milestone, !milestone && inclusive)
}

private fun chartBox(entry: JsonElement, label: String): ChartBox? {
    val item = entry as? JsonObject
    val name = item?.firstValue("label", "name").chartWords(24) ?: label
    val samples = ((item?.firstValue("values", "data") ?: entry) as? JsonArray)?.take(2000)
        ?.mapNotNull { it.chartNumber() }?.sorted()
    if (samples != null) {
        if (samples.isEmpty()) return null
        fun quantile(p: Double): Double {
            val x = samples.lastIndex * p
            val floor = floor(x).toInt()
            return samples[floor] + (samples[ceil(x).toInt()] - samples[floor]) * (x - floor)
        }
        val q1 = quantile(.25)
        val q3 = quantile(.75)
        val reach = (q3 - q1) * 1.5
        val (inside, outside) = samples.partition { it in q1 - reach..q3 + reach }
        return ChartBox(name, listOf(inside.first(), q1, quantile(.5), q3, inside.last()), outside.take(200))
    }
    if (item == null) return null
    val five = listOf(item.firstValue("min", "low", "lower", "whiskerLow"), item.firstValue("q1", "p25", "lowerQuartile"),
        item.firstValue("median", "med", "q2", "p50"), item.firstValue("q3", "p75", "upperQuartile"),
        item.firstValue("max", "high", "upper", "whiskerHigh")).map { it.chartNumber() ?: return null }.sorted()
    return ChartBox(name, five, (item["outliers"] as? JsonArray).orEmpty().take(200).mapNotNull { it.chartNumber() })
}

private fun chartCandle(entry: JsonElement, fallback: String): ChartCandle? {
    val item = entry as? JsonObject
    val row = entry as? JsonArray
    val labelled = row != null && row.size >= 5
    val label = item?.firstValue("t", "time", "date", "label", "x") ?: if (labelled) row?.first() else null
    val values = if (item != null) listOf(item.firstValue("o", "open"), item.firstValue("h", "high"),
        item.firstValue("l", "low"), item.firstValue("c", "close"), item.firstValue("v", "volume", "vol"))
        else row?.drop(if (labelled) 1 else 0) ?: return null
    if (values.size < 4) return null
    val (o, h, l, c) = values.take(4).map { it.chartNumber() ?: return null }
    return ChartCandle(label.chartWords(24) ?: fallback, o, maxOf(o, c, h), minOf(o, c, l), c,
        values.getOrNull(4).chartNumber()?.takeIf { it >= 0 })
}

private fun chartGauge(raw: JsonObject): DetailChart.Gauge {
    val value = requireNotNull((raw["value"] ?: (raw["values"] as? JsonArray)?.firstOrNull()).chartNumber())
    var lo = raw["min"].chartNumber() ?: 0.0
    val given = raw["max"].chartNumber()
    var hi = given ?: if (value > 100 && lo < value) {
        val magnitude = 10.0.pow(floor(log10(value)))
        listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * magnitude >= value } * magnitude
    } else 100.0
    if (hi == lo || given == null && hi < lo) hi = lo + max(abs(lo), 1.0)
    if (hi < lo) { val temp = hi; hi = lo; lo = temp }
    val bands = (raw.firstValue("bands", "ranges") as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull {
        val to = it.firstValue("to", "max").chartNumber()?.coerceIn(lo, hi)?.takeIf { v -> v > lo } ?: return@mapNotNull null
        val tone = when (it.firstValue("tone", "color").chartWords()) {
            "good", "success", "positive", "green" -> "good"
            "warn", "warning", "caution", "yellow", "orange" -> "warn"
            "bad", "danger", "error", "negative", "red" -> "bad"
            "info", "blue", "neutral" -> "info"
            else -> return@mapNotNull null
        }
        to to tone
    }.sortedBy { it.first }.distinctBy { it.first }.take(6)
    return DetailChart.Gauge(value, PlotAxis(lo, hi), raw.firstValue("label", "name").chartWords(),
        raw.firstValue("target", "goal").chartNumber(), bands)
}

internal fun chartDetail(raw: JsonObject): ReplyGraph? {
    val kind = raw["kind"].chartWords()
    var clipped = false
    fun list(vararg keys: String) = (raw.firstValue(*keys) as? JsonArray).orEmpty()
    fun category(index: Int) = list("categories").getOrNull(index).chartWords(24) ?: (index + 1).toString()
    val detail = when (kind) {
        "gauge", "meter", "dial" -> {
            raw.only("kind", "unit", "caption", "value", "values", "min", "max", "bands", "ranges", "target", "goal", "name", "label")
            chartGauge(raw)
        }
        "heatmap", "heat", "calendar", "matrix" -> {
            raw.only("kind", "unit", "caption", "values", "matrix", "data", "x", "y", "columns", "categories", "rows", "min", "max")
            val data = list("values", "matrix", "data")
            val x = list("x", "columns", "categories")
            val y = list("y", "rows")
            require(data.isNotEmpty())
            val grid = if (data.all { it is JsonArray }) data.map { it.jsonArray.toList() } else data.chunked(x.size.takeIf { it > 0 } ?: data.size)
            val w = max(x.size, grid.maxOf { it.size })
            val h = max(y.size, grid.size)
            val width = w.coerceAtMost(60)
            require(width > 0)
            val height = minOf(h, 31, 400 / width)
            clipped = width < w || height < h
            val values = List(width * height) { i -> grid.getOrNull(i / width)?.getOrNull(i % width).chartNumber() }
            val finite = values.filterNotNull()
            require(finite.isNotEmpty())
            val lo = raw["min"].chartNumber() ?: finite.min()
            val hi = raw["max"].chartNumber() ?: finite.max()
            DetailChart.Heat(List(width) { x.getOrNull(it).chartWords() ?: (it + 1).toString() },
                List(height) { y.getOrNull(it).chartWords() ?: (it + 1).toString() }, values,
                if (hi > lo) PlotAxis(lo, hi) else plotFit(finite, false))
        }
        "gantt", "timeline", "schedule", "roadmap" -> {
            raw.only("kind", "caption", "tasks", "items", "data", "series", "today")
            val rows = list("tasks", "items", "data", "series")
            clipped = rows.size > 40
            val today = if (raw["today"].chartFlag()) LocalDate.now().toEpochDay() * 86400L else chartDate(raw["today"])?.first
            DetailChart.Gantt(rows.filterIsInstance<JsonObject>().mapNotNull(::parseTask).take(40), today)
        }
        "funnel", "waterfall", "bridge" -> {
            raw.only("kind", "unit", "caption", "steps", "stages", "items", "data", "values", "categories", "series")
            val funnel = kind == "funnel"
            val limit = if (funnel) 12 else 40
            val rows = list("steps", "stages", "items", "data", "values").ifEmpty {
                ((list("series").firstOrNull() as? JsonObject)?.get("values") as? JsonArray).orEmpty()
            }
            clipped = rows.size > limit
            var running = 0.0
            val steps = rows.take(limit).mapIndexed { i, entry ->
                val obj = entry as? JsonObject
                val pair = entry as? JsonArray
                val name = (obj?.firstValue("name", "label", "step", "stage") ?: pair?.firstOrNull()).chartWords() ?: category(i)
                val total = !funnel && (obj?.firstValue("total", "isTotal").chartFlag() || obj?.get("type").chartWords() == "total")
                val amount = (obj?.firstValue("value", "amount", "count") ?: pair?.getOrNull(1) ?: entry).chartNumber()
                val value = if (funnel) amount?.coerceAtLeast(0.0) else amount
                val from = if (total || funnel) 0.0 else running
                running = if (total) value ?: running else from + (value ?: 0.0)
                ChartStep(name, value, total, from, running)
            }
            require(steps.any { it.value != null })
            DetailChart.Steps(steps, funnel)
        }
        "boxplot", "box", "boxPlot", "whisker" -> {
            raw.only("kind", "unit", "caption", "boxes", "series", "groups", "data", "values", "categories",
                "horizontal", "orientation", "direction")
            val rows = list("boxes", "series", "groups", "data").ifEmpty { listOfNotNull(raw["values"]) }
            clipped = rows.size > 20
            DetailChart.Boxes(rows.take(20).mapIndexedNotNull { i, entry -> chartBox(entry, category(i)) },
                raw["horizontal"].chartFlag() || raw.firstValue("orientation", "direction").chartWords() == "horizontal")
        }
        "candlestick", "candle", "kline", "ohlc" -> {
            raw.only("kind", "unit", "caption", "candles", "data", "ohlc", "series", "values", "categories", "rise", "up")
            val rows = list("candles", "data", "ohlc", "series", "values")
            clipped = rows.size > 250
            val candles = rows.takeLast(250).mapIndexedNotNull { i, entry -> chartCandle(entry, category(i + max(0, rows.size - 250))) }
            DetailChart.Candles(candles, raw.firstValue("rise", "up").chartWords() != "green")
        }
        else -> return null
    }
    require(detail.count > 0)
    return ReplyGraph(detail, raw["unit"].chartWords(12).orEmpty(), raw["caption"].chartWords(200), clipped)
}

internal fun ReplyGraph.summary(s: L10n): String {
    fun n(v: Double) = plotNumber(v) + if (unit.isBlank()) "" else " $unit"
    return s.viewUiSummaryChart(when (val g = chart) {
        is DetailChart.Gauge -> (g.label?.let { "$it=" } ?: "") + n(g.value)
        is DetailChart.Heat -> {
            val peak = g.values.indices.maxBy { g.values[it] ?: Double.NEGATIVE_INFINITY }
            s.viewChartSummaryHeat(g.rows.size.toLong(), g.columns.size.toLong(), g.label(peak), n(g.values[peak]!!))
        }
        is DetailChart.Gantt -> s.viewChartSummaryGantt(g.count.toLong(), chartDateLabel(g.start), chartDateLabel(g.end))
        is DetailChart.Steps -> g.items.joinToString(", ") { step ->
            step.name + "=" + when {
                step.total -> n(step.end)
                step.value == null -> "—"
                else -> (if (!g.funnel && step.value > 0) "+" else "") + n(step.value)
            }
        }
        is DetailChart.Boxes -> g.items.joinToString(", ") { s.viewChartMedianOf(it.name, n(it.five[2])) }
        is DetailChart.Candles -> s.viewChartSummaryCandles(g.count.toLong(), n(g.items.last().close), g.change(g.count - 1))
    })
}

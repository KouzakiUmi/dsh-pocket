package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlin.math.*
import kotlinx.serialization.json.*

internal const val plotSamples = 161
internal data class PlotAxis(val low: Double, val high: Double) {
    val span = high - low
    init { require(low.isFinite() && high.isFinite() && span.isFinite() && span > 0) }
    fun at(fraction: Double) = low + span * fraction
    fun fraction(at: Double) = (at - low) / span

    fun zoom(home: PlotAxis, at: Double, delta: Double, factor: Double): PlotAxis {
        if (!factor.isFinite() || factor <= 0) return this
        val anchor = this.at(at)
        val least = min(home.span, max(home.span * 1e-6, abs(anchor) * 1e-9))
        val most = max(home.span, min(home.span * 1e4, 1e300))
        val width = (span / factor).coerceIn(least, most)
        val a = anchor - (at + delta) * width
        val b = a + width
        return if (a.isFinite() && b.isFinite() && b > a && (b - a).isFinite()) PlotAxis(a, b) else this
    }
}

internal class PlotPoint(
    val x: Double, val y: Double, val label: String? = null, val magnitude: Double? = null,
    val series: Int = 0, val mark: Boolean = false,
)

internal class PlotCurve(val name: String?, val formula: VisualFormula, val domain: PlotAxis?) {
    fun at(x: Double) = if (domain == null || x in domain.low..domain.high) formula.at(x) else null
    fun sample(axis: PlotAxis) = List(plotSamples) { i -> at(axis.at(i.toDouble() / (plotSamples - 1))) }
}

internal class ReplyPlot(
    val x: PlotAxis, val y: PlotAxis, val curves: List<PlotCurve>, val points: List<PlotPoint>,
    val names: List<String?>, val xLabel: String?, val yLabel: String?, val caption: String?,
    val scatter: Boolean = false, val trend: Boolean = false, val unit: String = "", val xUnit: String = "",
    val clippedPoints: Long? = null, val clippedSeries: Long? = null,
) : ReplyPart {
    fun summary(s: L10n): String {
        if (scatter) {
            val kind = if (points.any { it.magnitude != null }) s.viewChartBubble else s.viewChartScatter
            return s.viewUiSummaryChart(s.viewChartSummaryPoints(kind, points.size.toLong()))
        }
        val parts = names.filterNotNull().toMutableList()
        val count = points.count { !it.mark }
        if (count > 0) parts += count.toString()
        return s.viewUiSummaryPlot(parts.joinToString("/"))
    }
}

internal fun plotFit(values: List<Double>, clip: Boolean = true): PlotAxis {
    if (values.isEmpty()) return PlotAxis(-1.0, 1.0)
    val sorted = values.sorted()
    var lo = sorted.first()
    var hi = sorted.last()
    if (clip && sorted.size >= 40) {
        val cut = ceil(sorted.size * .01).toInt()
        val inner = sorted[sorted.lastIndex - cut] - sorted[cut]
        if (inner > 0 && hi - lo > inner * 4) {
            lo = sorted[cut]
            hi = sorted[sorted.lastIndex - cut]
        }
    }
    val flat = hi - lo <= max(abs(lo), abs(hi)) * 1e-9
    val room = if (flat) max(abs(lo) * .1, 1.0) else hi * .08 - lo * .08
    val bottom = lo - room
    val top = hi + room
    val a = if (bottom.isFinite() && (hi - bottom).isFinite()) bottom else lo
    val b = if (top.isFinite() && (top - a).isFinite()) top else hi
    return PlotAxis(a, b)
}

private fun JsonElement?.finite(scatter: Boolean = false): Double? {
    val n = this as? JsonPrimitive ?: return null
    if (n.isString && !scatter) return null
    val text = if (scatter) n.content.trim().removeSuffix("%").replace(",", "").replace("_", "") else n.content
    return text.toDoubleOrNull()?.takeIf(Double::isFinite)
}

private fun JsonElement?.range(): PlotAxis? {
    val pair = this as? JsonArray ?: return null
    if (pair.size != 2) return null
    val a = pair[0].finite() ?: return null
    val b = pair[1].finite() ?: return null
    return if (a < b && (b - a).isFinite()) PlotAxis(a, b) else null
}

private fun JsonElement?.words(limit: Int) = (this as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf {
    it.isNotEmpty() && it.none { c -> c.category == CharCategory.FORMAT || c.isISOControl() }
}?.take(limit)

private fun JsonElement.point(series: Int = 0, scatter: Boolean = false, mark: Boolean = false): PlotPoint? {
    val obj = this as? JsonObject
    val pair = this as? JsonArray
    if (pair != null && (mark || !scatter && pair.size != 2)) return null
    val x = (obj?.get("x") ?: pair?.getOrNull(0)).finite(scatter) ?: return null
    val y = (obj?.get("y") ?: pair?.getOrNull(1)).finite(scatter) ?: return null
    val label = if (scatter || mark) (obj?.get("label") ?: obj?.get("name") ?: pair?.getOrNull(3)).words(24) else null
    val size = if (scatter) (obj?.get("size") ?: obj?.get("r") ?: obj?.get("z") ?: pair?.getOrNull(2))
        .finite(true)?.takeIf { it > 0.0 } else null
    return PlotPoint(x, y, label, size, series, mark)
}

internal fun visualPlot(obj: JsonObject, data: JsonElement?): ReplyPlot {
    obj.only("x", "domain", "y", "yRange", "fn", "fns", "functions", "points", "marks", "xLabel", "yLabel", "caption")
    val x = obj["x"].range() ?: obj["domain"].range() ?: PlotAxis(-10.0, 10.0)
    val fn = obj["fn"] ?: obj["fns"] ?: obj["functions"] ?: (obj["y"] as? JsonPrimitive)
    val functions = (fn as? JsonArray)?.toList() ?: listOfNotNull(fn)
    val curves = functions.asSequence().mapNotNull { item ->
        val config = item as? JsonObject
        val source = (config?.get("fn") ?: config?.get("y") ?: config?.get("expr") ?: item) as? JsonPrimitive
        if (source == null || !source.isString) return@mapNotNull null
        val formula = VisualFormula.compile(source.content, data) ?: return@mapNotNull null
        PlotCurve(config?.get("name").words(40), formula, config?.get("x").range() ?: config?.get("domain").range())
    }.take(4).toList()
    val rawPoints = (obj["points"] as? JsonArray).orEmpty()
    val rawMarks = (obj["marks"] as? JsonArray).orEmpty()
    val points = rawPoints.asSequence().mapNotNull { it.point() }.take(200).toList() +
        rawMarks.take(8).mapNotNull { it.point(mark = true) }
    require(curves.isNotEmpty() || points.isNotEmpty())
    val y = obj["yRange"].range() ?: obj["y"].range() ?:
        plotFit(curves.flatMap { it.sample(x).filterNotNull() } + points.map { it.y })
    return ReplyPlot(x, y, curves, points, curves.map { it.name }, obj["xLabel"].words(12), obj["yLabel"].words(12),
        obj["caption"].words(200), clippedSeries = 4L.takeIf { functions.size > 4 },
        clippedPoints = if (rawPoints.size > 200) 200L else 8L.takeIf { rawMarks.size > 8 })
}

internal fun visualScatter(obj: JsonObject): ReplyPlot {
    obj.only("kind", "series", "points", "unit", "xUnit", "xLabel", "yLabel", "caption", "trend")
    val input = obj["series"] ?: obj.getValue("points")
    fun isPoint(p: JsonElement) = p is JsonArray && p.size in 2..4 && p[0] !is JsonArray ||
        p is JsonObject && "x" in p && "y" in p
    val groups = if (input is JsonArray && !input.all(::isPoint)) input.toList() else listOf(input)
    val names = mutableListOf<String?>()
    val points = mutableListOf<PlotPoint>()
    var trimmed = false
    for (group in groups.take(6)) {
        val item = group as? JsonObject
        val data = (item?.get("points") ?: item?.get("data") ?: item?.get("values") ?: group) as? JsonArray ?: continue
        val series = names.size
        names += item?.get("name").words(40)
        for (entry in data) {
            if (points.size >= 300) { trimmed = true; break }
            entry.point(series, scatter = true)?.let { points += it }
        }
    }
    require(points.isNotEmpty())
    return ReplyPlot(plotFit(points.map { it.x }, false), plotFit(points.map { it.y }, false),
        emptyList(), points, names, obj["xLabel"].words(40), obj["yLabel"].words(40), obj["caption"].words(200),
        scatter = true, trend = (obj["trend"] as? JsonPrimitive)?.booleanOrNull == true,
        unit = obj["unit"].words(12).orEmpty(), xUnit = obj["xUnit"].words(12).orEmpty(),
        clippedPoints = 300L.takeIf { trimmed }, clippedSeries = 6L.takeIf { groups.size > 6 })
}

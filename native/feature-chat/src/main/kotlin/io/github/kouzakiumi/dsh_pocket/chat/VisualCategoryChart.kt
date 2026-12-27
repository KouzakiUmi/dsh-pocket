package io.github.kouzakiumi.dsh_pocket.chat

import android.graphics.Paint
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.*
import kotlin.math.*

// Port of app/lib/ui/chat/dsh_ui/dsh_ui_chart_model.dart and dsh_ui_chart_radar.dart,
// © 2026 Fei2411 and DS Bot contributors, Apache-2.0.
internal fun categoryChart(obj: JsonObject, model: Boolean): ReplyPart.Chart {
    if (model) obj.only("kind", "categories", "series", "values", "unit", "caption", "unitRight", "rightUnit", "stacked", "min", "max")
    else obj.only("kind", "categories", "series", "values", "unit", "caption")
    val raw = obj["kind"].chartWords()
    val input = obj.getValue("categories").jsonArray
    require(input.isNotEmpty())
    val categories = input.take(60).map { it.chartWords(40) ?: "" }
    val kind = when (raw) {
        null, "bar", "column", "columns" -> "bar"
        "hbar", "barh", "horizontal", "horizontalBar" -> "hbar"
        "line", "spline" -> "line"
        "area" -> "area"
        "donut", "pie", "doughnut", "ring" -> "donut"
        else -> {
            require(model)
            when (raw) {
                "radar", "spider" -> if (categories.size in 3..12) "radar" else "bar"
                "stackedBar", "stacked", "stackedColumn", "mixed", "combo" -> "bar"
                "stackedHorizontal", "stackedHbar" -> "hbar"
                "stackedArea" -> "area"
                else -> error("Unknown chart")
            }
        }
    }
    val source = obj.firstValue("series", "values")
    val items = if (source is JsonArray && source.any { it !is JsonPrimitive }) source.toList() else listOfNotNull(source)
    val limit = when (kind) { "radar" -> 4; "donut" -> 1; else -> 6 }
    val valid = items.filter { it is JsonArray || (it as? JsonObject)?.get("values") is JsonArray }
    val series = valid.take(limit).map { item ->
        val config = item as? JsonObject
        if (model) config?.only("name", "values", "type", "kind", "axis") else config?.only("name", "values")
        val values = (config?.get("values") ?: item).jsonArray
        val gaps = mutableSetOf<Int>()
        val points = List(categories.size) { i ->
            val rawValue = values.getOrNull(i)
            require(rawValue == null || rawValue is JsonPrimitive)
            rawValue.chartNumber() ?: 0.0.also { gaps += i }
        }
        if (kind == "donut") require(points.all { it >= 0 } && points.sum() > 0)
        val line = kind == "bar" && config?.firstValue("kind", "type").chartWords() in setOf("line", "area", "spline")
        val right = kind in setOf("bar", "line", "area") && config?.get("axis").chartWords() in setOf("right", "secondary", "y2")
        ReplyPart.Series(config?.get("name").chartWords(40), points, gaps, line, right)
    }
    require(series.any { it.gaps.size != categories.size })
    val allRight = series.all { it.right }
    val lines = if (allRight) series.map { it.copy(right = false) } else series
    val stacked = (obj["stacked"].chartFlag() || raw?.startsWith("stacked") == true) &&
        kind in setOf("bar", "hbar", "area") && lines.count { !it.line && !it.right } >= 2
    val unit = obj["unit"].chartWords(12).orEmpty()
    val secondary = obj.firstValue("unitRight", "rightUnit").chartWords(12)
    return ReplyPart.Chart(kind, categories, lines, if (allRight) secondary ?: unit else unit,
        obj["caption"].chartWords(200), stacked, secondary.takeIf { lines.any { line -> line.right } }.orEmpty(),
        obj["min"].chartNumber().takeIf { kind == "radar" }, obj["max"].chartNumber().takeIf { kind == "radar" },
        input.size > 60, valid.size > limit)
}

internal class ChartLayer(
    val source: ReplyPart.Series, val ordinal: Int, val baseline: List<Double>, val top: List<Double>, val lane: Int,
)

internal class CategoryGeometry(val layers: List<ChartLayer>, val lanes: Int, val left: PlotAxis, val right: PlotAxis)

/** Positive and negative stacks grow away from zero independently. A secondary axis and a
 * superimposed line never contribute to the stack, even when the right units are the same. */
internal fun ReplyPart.Chart.geometry(): CategoryGeometry {
    val up = DoubleArray(categories.size)
    val down = DoubleArray(categories.size)
    var lanes = if (stacked) 1 else 0
    val layers = series.mapIndexed { i, line ->
        val stack = stacked && !line.line && !line.right
        val base = line.values.mapIndexed { j, value ->
            if (!stack) 0.0 else {
                val totals = if (value >= 0) up else down
                val from = totals[j]
                totals[j] += value
                from
            }
        }
        val lane = if (stack || line.line) 0 else lanes++
        ChartLayer(line, i, base, line.values.mapIndexed { j, value -> base[j] + value }, lane)
    }
    fun scale(right: Boolean): PlotAxis {
        val points = layers.filter { it.source.right == right }.flatMap { it.top }
        val lo = minimum ?: min(0.0, points.minOrNull() ?: 0.0)
        val hi = maximum ?: max(0.0, points.maxOrNull() ?: 1.0)
        return if (hi > lo) PlotAxis(lo, hi) else PlotAxis(lo, lo + max(1.0, abs(lo)))
    }
    return CategoryGeometry(layers.sortedBy { it.source.line }, max(1, lanes), scale(false), scale(true))
}

internal fun ReplyPart.Chart.hit(x: Float, y: Float, width: Float, height: Float): Int {
    val n = categories.size
    if (kind == "radar") {
        val angle = atan2((x - width / 2).toDouble(), (height / 2 - y).toDouble())
        return ((angle / (2 * PI) * n).roundToInt() + n) % n
    }
    val fraction = if (kind == "hbar") y / height else x / width
    return (n * fraction).toInt().coerceIn(0, n - 1)
}

internal fun DrawScope.drawCategoryChart(
    chart: ReplyPart.Chart, geo: CategoryGeometry, palette: List<Color>, scheme: ColorScheme, picked: Int?,
) {
    val count = chart.categories.size
    val w = size.width
    val h = size.height
    if (chart.kind == "donut") {
        val radius = size.minDimension * .39f
        val origin = center - Offset(radius, radius)
        val values = chart.series.first().values
        val total = values.sum()
        var angle = -90f
        values.forEachIndexed { j, v ->
            val sweep = (360 * v / total).toFloat()
            drawArc(palette[j % palette.size], angle, sweep, false, origin, Size(radius * 2, radius * 2),
                style = Stroke(radius * .44f))
            angle += sweep
        }
        return
    }
    if (chart.kind == "radar") {
        val r = min(h * .37f, w * .28f)
        fun point(i: Int, fraction: Float): Offset {
            val theta = 2 * PI * i / count
            return center + Offset(sin(theta).toFloat(), -cos(theta).toFloat()) * r * fraction
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = scheme.onSurfaceVariant.toArgb()
            textSize = 11.sp.toPx()
        }
        for (i in 0 until count) {
            drawLine(if (i == picked) scheme.primary else scheme.outlineVariant, center, point(i, 1f))
            for (j in 1..4) drawLine(scheme.outlineVariant, point(i, j / 4f), point(i + 1, j / 4f))
            val label = chart.categories[i]
            val max = w * .27f
            val shown = if (paint.measureText(label) <= max) label else label.take(paint.breakText(label, true, max, null)) + "…"
            val pos = point(i, 1.21f)
            drawContext.canvas.nativeCanvas.drawText(shown, pos.x, pos.y + paint.textSize * .33f, paint)
        }
        for (layer in geo.layers) {
            val color = palette[layer.ordinal]
            val polygon = Path()
            for ((i, v) in layer.top.withIndex()) {
                val p = point(i, if (i in layer.source.gaps) 0f else geo.left.fraction(v).coerceIn(0.0, 1.0).toFloat())
                if (i == 0) polygon.moveTo(p.x, p.y) else polygon.lineTo(p.x, p.y)
                if (i !in layer.source.gaps) drawCircle(color, (if (i == picked) 4 else 2).dp.toPx(), p)
            }
            polygon.close()
            drawPath(polygon, color.copy(alpha = .12f))
            drawPath(polygon, color, style = Stroke(1.6.dp.toPx()))
        }
        return
    }
    val horizontal = chart.kind == "hbar"
    fun point(i: Int, value: Double, axis: PlotAxis): Offset {
        val a = (i + .5f) / count
        val b = axis.fraction(value).coerceIn(0.0, 1.0).toFloat()
        return if (horizontal) Offset(w * b, h * a) else Offset(w * a, h * (1 - b))
    }
    picked?.let { selected ->
        if (horizontal) drawRect(scheme.primary.copy(alpha = .12f), Offset(0f, selected * h / count), Size(w, h / count))
        else drawRect(scheme.primary.copy(alpha = .12f), Offset(selected * w / count, 0f), Size(w / count, h))
    }
    val zero = point(0, 0.0, geo.left)
    if (horizontal) drawLine(scheme.outlineVariant, Offset(zero.x, 0f), Offset(zero.x, h))
    else drawLine(scheme.outlineVariant, Offset(0f, zero.y), Offset(w, zero.y))
    for (layer in geo.layers) {
        val color = palette[layer.ordinal]
        val axis = if (layer.source.right) geo.right else geo.left
        val slot = (if (horizontal) h else w) * .78f / count / geo.lanes
        val delta = slot * (layer.lane - geo.lanes / 2f)
        val asLine = layer.source.line || chart.kind == "line" || chart.kind == "area"
        for ((i, value) in layer.top.withIndex()) {
            if (i in layer.source.gaps) continue
            val p = point(i, value, axis)
            val base = point(i, layer.baseline[i], axis)
            if (asLine) {
                if (i > 0 && i - 1 !in layer.source.gaps) {
                    val last = point(i - 1, layer.top[i - 1], axis)
                    if (chart.kind == "area") {
                        val start = point(i - 1, layer.baseline[i - 1], axis)
                        drawPath(Path().apply {
                            moveTo(last.x, last.y); lineTo(p.x, p.y)
                            lineTo(base.x, base.y); lineTo(start.x, start.y); close()
                        }, color.copy(alpha = if (chart.stacked) .32f else .13f))
                    }
                    drawLine(color, last, p, 2.dp.toPx())
                }
                drawCircle(color, (if (i == picked) 4 else 2).dp.toPx(), p)
            } else if (horizontal) {
                drawRect(color, Offset(min(p.x, base.x), p.y + delta), Size(abs(p.x - base.x), slot * .92f))
            } else {
                drawRect(color, Offset(p.x + delta, min(p.y, base.y)), Size(slot * .92f, abs(p.y - base.y)))
            }
        }
    }
}

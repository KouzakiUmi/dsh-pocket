package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlin.math.*

private fun DetailChart.title(s: L10n) = when (this) {
    is DetailChart.Gauge -> label ?: s.viewChartGauge
    is DetailChart.Gantt -> s.viewChartGantt
    is DetailChart.Heat -> s.viewChartHeatmap
    is DetailChart.Steps -> if (funnel) s.viewChartFunnel else s.viewChartWaterfall
    is DetailChart.Boxes -> s.viewChartBoxplot
    is DetailChart.Candles -> s.viewChartCandlestick
}

internal fun ReplyGraph.readout(index: Int, s: L10n): String {
    fun number(n: Double?) = if (n == null) "—" else plotNumber(n) + unit
    return when (val g = chart) {
        is DetailChart.Gauge -> s.viewChartGaugeSemantics(number(g.value), number(g.axis.low), number(g.axis.high)) +
            g.target?.let { " · " + s.viewChartTarget(number(it)) }.orEmpty()
        is DetailChart.Heat -> g.label(index) + "   " + number(g.values[index])
        is DetailChart.Gantt -> with(g.tasks[index]) {
            val dates = if (milestone) s.viewChartMilestoneSemantics(name, chartDateLabel(from))
                else s.viewChartTaskSemantics(name, chartDateLabel(from), chartDateLabel(if (inclusiveDate) to - 86400 else to))
            listOfNotNull(group, dates, progress?.let { s.viewChartProgressSemantics(visualNumber(it * 100) + "%") })
                .joinToString(" · ")
        }
        is DetailChart.Steps -> with(g.items[index]) {
            when {
                g.funnel -> {
                    val base = g.items.getOrNull(index - 1)?.value
                    val percent = if (base == null || base <= 0 || value == null) "—" else visualNumber(value / base * 100) + "%"
                    s.viewChartStageSemantics(name, number(value), percent)
                }
                total -> s.viewChartTotalSemantics(name, number(end))
                else -> s.viewChartStepSemantics(name, number(value), number(end))
            }
        }
        is DetailChart.Boxes -> with(g.items[index]) {
            s.viewChartBoxSemantics(name, number(five[0]), number(five[1]), number(five[2]), number(five[3]), number(five[4])) +
                if (outliers.isEmpty()) "" else " · " + s.viewChartOutliers(outliers.size.toLong())
        }
        is DetailChart.Candles -> with(g.items[index]) {
            listOfNotNull(label, s.viewChartOpen + " " + number(open), s.viewChartHigh + " " + number(high),
                s.viewChartLow + " " + number(low), s.viewChartClose + " " + number(close),
                s.viewChartChange + " " + g.change(index), volume?.let { s.viewChartVolume + " " + plotNumber(it) })
                .joinToString(" · ")
        }
    }
}

private val DetailChart.verticalList get() = this is DetailChart.Gantt || this is DetailChart.Steps && funnel ||
    this is DetailChart.Boxes && horizontal
private val DetailChart.widthCount get() = if (this is DetailChart.Heat) columns.size else if (verticalList) 1 else count
private val DetailChart.heightCount get() = if (this is DetailChart.Heat) rows.size else if (verticalList) count else 1

internal fun DetailChart.indexAt(u: Float, v: Float) =
    (v * heightCount).toInt().coerceIn(0, heightCount - 1) * widthCount +
        (u * widthCount).toInt().coerceIn(0, widthCount - 1)

@Composable
internal fun DetailFigure(graph: ReplyGraph, s: L10n, fullHeight: Dp? = null, capture: Boolean = false) {
    val g = graph.chart
    val colors = visualPalette()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val background = MaterialTheme.colorScheme.surface
    val summary = remember(graph, s) { graph.summary(s) }
    var picked by remember(graph) { mutableStateOf<Int?>(null) }
    val active = picked ?: if (g is DetailChart.Candles) g.count - 1 else 0
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(g.title(s), style = type.labelLarge, color = muted)
        val gauge = g is DetailChart.Gauge
        val wide = fullHeight != null && g.widthCount > 12
        val height = when {
            gauge -> 135.dp
            g.heightCount > 1 -> (g.heightCount * if (fullHeight == null && !capture) 22 else 32).coerceAtLeast(72).dp
            else -> fullHeight ?: 185.dp
        }
        val read = when {
            capture || gauge -> Modifier
            else -> Modifier.pointerInput(graph) {
                detectTapGestures { pos ->
                    val hit = g.indexAt(pos.x / size.width, pos.y / size.height)
                    picked = hit.takeIf { it != picked }
                }
            }.then(if (wide) Modifier else Modifier.pointerInput(graph) {
                detectHorizontalDragGestures { change, _ ->
                    picked = g.indexAt(change.position.x / size.width, change.position.y / size.height)
                }
            })
        }
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val slot = if (wide) maxOf(maxWidth, (g.widthCount * if (g is DetailChart.Candles) 10 else 30).dp) else maxWidth
            Box(if (wide) Modifier.horizontalScroll(rememberScrollState()) else Modifier) {
                Canvas(Modifier.width(slot).height(height).then(read).testTag("dsh-ui-chart")
                    .semantics { contentDescription = summary }) {
                    if (g !is DetailChart.Gauge) {
                        picked?.let { i ->
                            val w = size.width / g.widthCount
                            val h = size.height / g.heightCount
                            drawRect(colors.first().copy(alpha = .12f), Offset(w * (i % g.widthCount), h * (i / g.widthCount)), Size(w, h))
                        }
                    }
                    drawChart(g, colors, muted, background, picked)
                }
            }
            if (g is DetailChart.Gauge) {
                Text(plotNumber(g.value) + graph.unit, style = type.headlineSmall,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
            }
        }
        if (g is DetailChart.Heat) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(g.columns.first(), style = type.labelSmall, color = muted)
                if (g.columns.size > 1) Text(g.columns.last(), style = type.labelSmall, color = muted)
            }
        }
        val showAll = g.count <= 8 && (g is DetailChart.Steps || g is DetailChart.Gantt || g is DetailChart.Boxes)
        if (showAll && picked == null) for (i in 0 until g.count) {
            Text(graph.readout(i, s), style = type.bodySmall, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        } else Text(graph.readout(active, s), modifier = Modifier.testTag("dsh-ui-readout"),
            style = type.bodySmall, color = if (picked == null) muted else MaterialTheme.colorScheme.onSurface)
        if (graph.clipped) Text(when (g) {
            is DetailChart.Candles -> s.viewChartLastCandles(250)
            is DetailChart.Heat -> s.viewChartFirstCells(g.rows.size.toLong(), g.columns.size.toLong())
            else -> s.viewChartFirstItems(g.count.toLong())
        }, style = type.labelSmall, color = muted)
        graph.caption?.let { Text(it, style = type.bodySmall) }
    }
}

private fun DrawScope.drawChart(
    chart: DetailChart, palette: List<Color>, muted: Color, background: Color, picked: Int?,
) {
    val w = size.width
    val h = size.height
    val ink = palette[0]
    val green = palette[1]
    val red = palette[4]
    val hairline = 1.dp.toPx()
    fun rect(color: Color, a: Offset, b: Offset) {
        drawRect(color, Offset(min(a.x, b.x), min(a.y, b.y)), Size(max(1f, abs(a.x - b.x)), max(1f, abs(a.y - b.y))))
    }
    when (chart) {
        is DetailChart.Gauge -> {
            val r = min(w * .45f, h * .87f)
            val c = Offset(w / 2f, h * .95f)
            val rim = r * .16f
            fun arc(color: Color, from: Float, to: Float) {
                drawArc(color, 180 + from * 180, (to - from) * 180, false, c - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(rim))
            }
            arc(muted.copy(alpha = .12f), 0f, 1f)
            var last = 0f
            for ((value, tone) in chart.bands) {
                val end = chart.axis.fraction(value).toFloat()
                val color = when (tone) { "good" -> green; "warn" -> palette[2]; "bad" -> red; else -> palette[5] }
                arc(color, last, end)
                last = end
            }
            val now = chart.axis.fraction(chart.value).coerceIn(0.0, 1.0).toFloat()
            if (chart.bands.isEmpty()) arc(ink, 0f, now)
            fun marker(f: Float, color: Color) {
                val angle = PI * (1 + f)
                val v = Offset(cos(angle).toFloat(), sin(angle).toFloat())
                drawLine(color, c + v * (r - rim), c + v * (r + rim * .75f), 3.dp.toPx())
            }
            marker(now, ink)
            chart.target?.let { marker(chart.axis.fraction(it).coerceIn(0.0, 1.0).toFloat(), muted) }
        }
        is DetailChart.Heat -> {
            val dx = w / chart.columns.size
            val dy = h / chart.rows.size
            val gap = min(hairline, min(dx, dy) / 5f)
            for ((i, v) in chart.values.withIndex()) {
                val u = i % chart.columns.size
                val y = i / chart.columns.size
                val color = if (v == null) muted.copy(alpha = .07f) else
                    lerp(background, ink, .09f + .91f * chart.axis.fraction(v).coerceIn(0.0, 1.0).toFloat())
                val start = Offset(dx * u + gap, dy * y + gap)
                val shape = Size(dx - gap, dy - gap)
                drawRect(color, start, shape)
                if (i == picked) drawRect(muted, start, shape, style = Stroke(2 * hairline))
            }
        }
        is DetailChart.Gantt -> {
            val slot = h / chart.count
            val span = max(86400L, chart.end - chart.start)
            fun t(s: Long) = ((s - chart.start).toDouble() / span * w).toFloat()
            val groups = chart.tasks.map { it.group }.distinct()
            chart.tasks.forEachIndexed { i, task ->
                val color = palette[groups.indexOf(task.group) % palette.size]
                val y = slot * (i + .5f)
                val from = t(task.from)
                val to = t(task.to)
                val r = min(slot * .28f, 9.dp.toPx())
                drawLine(muted.copy(alpha = .10f), Offset(0f, y), Offset(w, y))
                if (task.milestone) drawPath(Path().apply {
                    moveTo(from, y - r); lineTo(from + r, y); lineTo(from, y + r); lineTo(from - r, y); close()
                }, color) else {
                    rect(color.copy(alpha = .33f), Offset(from, y - r), Offset(to, y + r))
                    rect(color, Offset(from, y - r), Offset(from + (to - from) * (task.progress ?: 1.0).toFloat(), y + r))
                }
            }
            chart.today?.takeIf { it in chart.start..chart.end }?.let {
                drawLine(red, Offset(t(it), 0f), Offset(t(it), h), hairline)
            }
        }
        is DetailChart.Steps -> {
            if (chart.funnel) {
                val step = h / chart.count
                val maximum = chart.items.maxOf { it.end }.takeIf { it > 0 } ?: 1.0
                chart.items.forEachIndexed { i, item ->
                    val a = (item.end / maximum * w / 2).toFloat()
                    val b = chart.items.getOrNull(i + 1)?.let { (it.end / maximum * w / 2).toFloat() } ?: a
                    val from = step * i
                    val to = from + step - hairline
                    drawPath(Path().apply {
                        moveTo(w / 2 - a, from); lineTo(w / 2 + a, from)
                        lineTo(w / 2 + b, to); lineTo(w / 2 - b, to); close()
                    }, ink.copy(alpha = 1f - .55f * i / chart.count))
                }
            } else {
                val axis = plotFit(chart.items.flatMap { listOf(it.start, it.end) }, false)
                fun y(n: Double) = ((1 - axis.fraction(n)) * h).toFloat()
                val slot = w / chart.count
                drawLine(muted, Offset(0f, y(0.0)), Offset(w, y(0.0)))
                chart.items.forEachIndexed { i, item ->
                    val color = if (item.total) ink else if (item.end > item.start) green else red
                    val left = slot * (i + .15f)
                    val right = slot * (i + .85f)
                    rect(color, Offset(left, y(item.start)), Offset(right, y(item.end)))
                    if (i < chart.count - 1) drawLine(muted, Offset(right, y(item.end)), Offset(right + slot * .3f, y(item.end)))
                }
            }
        }
        is DetailChart.Boxes -> {
            val axis = plotFit(chart.items.flatMap { it.five + it.outliers }, false)
            chart.items.forEachIndexed { index, box ->
                val (min, q1, median, q3, max) = box.five
                fun point(value: Double, offset: Float = 0f): Offset {
                    val slot = (index + .5f + offset) / chart.count
                    val pos = axis.fraction(value).toFloat()
                    return if (chart.horizontal) Offset(pos * w, slot * h) else Offset(slot * w, (1 - pos) * h)
                }
                drawLine(ink, point(min), point(max), hairline)
                for (v in listOf(min, max)) drawLine(ink, point(v, -.16f), point(v, .16f), hairline)
                rect(lerp(background, ink, .52f), point(q1, -.29f), point(q3, .29f))
                drawLine(ink, point(median, -.29f), point(median, .29f), 2 * hairline)
                for (dot in box.outliers) drawCircle(muted, 2.dp.toPx(), point(dot))
            }
        }
        is DetailChart.Candles -> {
            val axis = plotFit(chart.items.flatMap { listOf(it.high, it.low) }, false)
            val slot = w / chart.count
            val volume = chart.items.maxOf { it.volume ?: 0.0 }
            val height = if (volume > 0) h * .77f else h
            fun y(value: Double) = ((1 - axis.fraction(value)) * height).toFloat()
            chart.items.forEachIndexed { i, candle ->
                val x = slot * (i + .5f)
                val delta = slot * .30f
                val color = if ((candle.close >= candle.open) == chart.riseRed) red else green
                drawLine(color, Offset(x, y(candle.low)), Offset(x, y(candle.high)), min(slot / 2, hairline))
                rect(color, Offset(x - delta, y(candle.open)), Offset(x + delta, y(candle.close)))
                if (volume > 0 && candle.volume != null) {
                    val v = (h * .20 * candle.volume / volume).toFloat()
                    rect(color.copy(alpha = .46f), Offset(x - delta, h - v), Offset(x + delta, h))
                }
            }
        }
    }
}

package io.github.kouzakiumi.dsh_pocket.chat

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.util.Locale
import kotlin.math.*

internal fun plotNumber(n: Double): String = when {
    n == 0.0 -> "0"
    abs(n) < .0001 || abs(n) >= 1e7 -> String.format(Locale.US, "%.3g", n)
    else -> String.format(Locale.US, "%.5f", n).trimEnd('0').trimEnd('.')
}

private class PlotHit(val x: Double, val near: PlotPoint?)

private fun ReplyPlot.hit(x: PlotAxis, y: PlotAxis, u: Float, v: Float): PlotHit {
    val closest = points.minByOrNull { hypot(x.fraction(it.x) - u, y.fraction(it.y) - v) }
    val chosen = closest?.takeIf { scatter || curves.isEmpty() || hypot(x.fraction(it.x) - u, y.fraction(it.y) - v) < .055 }
    return PlotHit(chosen?.x ?: x.at(u.toDouble().coerceIn(0.0, 1.0)), chosen)
}

@Composable
internal fun visualPalette(): List<Color> {
    val scheme = MaterialTheme.colorScheme
    val colors = DshThemeTokens.colors
    return listOf(scheme.primary, colors.success, colors.warning, scheme.tertiary, colors.danger, colors.info)
}

@Composable
internal fun PlotFigure(plot: ReplyPlot, s: L10n, fullHeight: Dp? = null, capture: Boolean = false) {
    var x by remember(plot) { mutableStateOf(plot.x) }
    var y by remember(plot) { mutableStateOf(plot.y) }
    var selected by remember(plot) { mutableStateOf<PlotHit?>(null) }
    val full = fullHeight != null
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val palette = visualPalette()
    val textStyle = MaterialTheme.typography.labelSmall
    val summary = plot.summary(s)
    val samples = remember(plot, x) { plot.curves.map { it.sample(x) } }
    val scale = remember(plot) { plot.points.maxOfOrNull { it.magnitude ?: 0.0 } ?: 0.0 }
    fun reset() {
        x = plot.x
        y = plot.y
        selected = null
    }
    val tap = if (capture) Modifier else Modifier.pointerInput(plot, full) {
        // Publish the first readout on pointer-up. Waiting out a potential double tap makes
        // a single selection appear inert, especially while reading successive points.
        var previous: Offset? = null
        var released = 0L
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            val last = previous
            previous = null
            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
            up.consume()
            if (size.width <= 0 || size.height <= 0) return@awaitEachGesture
            val elapsed = down.uptimeMillis - released
            if (full && last != null &&
                elapsed in viewConfiguration.doubleTapMinTimeMillis..viewConfiguration.doubleTapTimeoutMillis &&
                (down.position - last).getDistance() <= viewConfiguration.touchSlop * 2
            ) {
                reset()
            } else {
                val hit = plot.hit(x, y, up.position.x / size.width, up.position.y / size.height)
                selected = if (selected?.x == hit.x && selected?.near === hit.near) null else hit
                previous = up.position
                released = up.uptimeMillis
            }
        }
    }
    val move = when {
        capture -> Modifier
        full -> Modifier.pointerInput(plot) {
            detectTransformGestures { anchor, pan, zoom, _ ->
                if (size.width > 0 && size.height > 0) {
                    selected = null
                    x = x.zoom(plot.x, anchor.x.toDouble() / size.width, pan.x.toDouble() / size.width, zoom.toDouble())
                    y = y.zoom(plot.y, 1.0 - anchor.y.toDouble() / size.height, -pan.y.toDouble() / size.height, zoom.toDouble())
                }
            }
        }
        else -> Modifier.pointerInput(plot) {
            detectHorizontalDragGestures { pointer, _ ->
                selected = plot.hit(x, y, pointer.position.x / size.width, pointer.position.y / size.height)
            }
        }
    }
    val titleX = (plot.xLabel ?: s.viewChartX) + plot.xUnit.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
    val titleY = (plot.yLabel ?: s.viewChartY) + plot.unit.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (plot.names.size > 1 || plot.names.any { it != null }) {
            for ((i, name) in plot.names.withIndex()) {
                Text("● " + (name ?: s.viewChartSeries(i + 1L)), style = textStyle, color = palette[i % palette.size])
            }
        }
        Text(titleY + "  " + plotNumber(y.high), style = textStyle, color = ink)
        Canvas(Modifier.fillMaxWidth().height(fullHeight ?: 200.dp).testTag("dsh-ui-plot")
            .semantics { contentDescription = summary }.then(tap).then(move)) {
            val w = size.width
            val h = size.height
            fun px(n: Double) = (x.fraction(n).coerceIn(-10.0, 11.0) * w).toFloat()
            fun py(n: Double) = ((1.0 - y.fraction(n)).coerceIn(-10.0, 11.0) * h).toFloat()
            for (i in 0..4) {
                val u = w * i / 4
                val v = h * i / 4
                drawLine(ink.copy(alpha = .14f), Offset(u, 0f), Offset(u, h))
                drawLine(ink.copy(alpha = .14f), Offset(0f, v), Offset(w, v))
            }
            clipRect {
                val axis = ink.copy(alpha = .48f)
                drawLine(axis, Offset(px(0.0), 0f), Offset(px(0.0), h), 1.dp.toPx())
                drawLine(axis, Offset(0f, py(0.0)), Offset(w, py(0.0)), 1.dp.toPx())
                for ((i, line) in samples.withIndex()) {
                    val color = palette[i % palette.size]
                    for (j in 1 until line.size) {
                        val start = line[j - 1] ?: continue
                        val end = line[j] ?: continue
                        if (abs(end - start) / y.span > 4.0) continue
                        drawLine(color, Offset(w * (j - 1) / line.lastIndex, py(start)),
                            Offset(w * j / line.lastIndex, py(end)), 2.dp.toPx(), StrokeCap.Round)
                    }
                }
                if (plot.trend) for (index in plot.names.indices) {
                    val group = plot.points.filter { it.series == index }
                    if (group.size < 2) continue
                    val cx = group.map { it.x }.average()
                    val cy = group.map { it.y }.average()
                    val slope = group.sumOf { (it.x - cx) * (it.y - cy) } / group.sumOf { (it.x - cx).pow(2) }
                    val left = cy + (x.low - cx) * slope
                    val right = cy + (x.high - cx) * slope
                    if (left.isFinite() && right.isFinite()) drawLine(palette[index % palette.size].copy(alpha = .62f),
                        Offset(0f, py(left)), Offset(w, py(right)), 1.5.dp.toPx())
                }
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink.toArgb(); textSize = 11.sp.toPx() }
                for (point in plot.points) {
                    val pos = Offset(px(point.x), py(point.y))
                    val color = palette[point.series % palette.size]
                    val magnitude = point.magnitude
                    val radius = if (magnitude == null) 3.5f else (3 + 11 * sqrt(magnitude / scale)).toFloat()
                    drawCircle(color.copy(alpha = if (magnitude == null) .95f else .54f), radius.dp.toPx(), pos)
                    if (point.mark && point.label != null) {
                        val left = (pos.x + 5.dp.toPx()).coerceIn(0f, max(0f, w - paint.measureText(point.label)))
                        drawContext.canvas.nativeCanvas.drawText(point.label, left, max(paint.textSize, pos.y - 6.dp.toPx()), paint)
                    }
                }
                selected?.let { hit ->
                    val u = px(hit.x)
                    drawLine(ink.copy(alpha = .6f), Offset(u, 0f), Offset(u, h), 1.dp.toPx())
                    hit.near?.let { drawCircle(ink, 5.dp.toPx(), Offset(u, py(it.y))) }
                    plot.curves.forEachIndexed { index, curve ->
                        curve.at(hit.x)?.let { drawCircle(palette[index], 4.dp.toPx(), Offset(u, py(it))) }
                    }
                }
            }
        }
        Text(plotNumber(y.low), style = textStyle, color = ink)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(plotNumber(x.low), style = textStyle, color = ink)
            Text(titleX, style = textStyle, color = ink)
            Text(plotNumber(x.high), style = textStyle, color = ink)
        }
        selected?.let { hit ->
            val rows = buildList {
                add(titleX + " = " + plotNumber(hit.x))
                hit.near?.let { point ->
                    val name = point.label ?: plot.names.getOrNull(point.series)
                    add((name ?: titleY) + " = " + plotNumber(point.y))
                }
                plot.curves.forEach { curve ->
                    val value = curve.at(hit.x)?.let(::plotNumber) ?: "—"
                    add((curve.name ?: titleY) + " = " + value)
                }
            }
            Text(rows.joinToString("   "), Modifier.testTag("dsh-ui-readout"), style = MaterialTheme.typography.labelLarge)
        }
        if (full) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.viewFullPlotHint, Modifier.weight(1f), style = textStyle, color = ink)
            if (x != plot.x || y != plot.y) TextButton(onClick = ::reset) { Text(s.viewFullReset) }
        }
        plot.caption?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        plot.clippedSeries?.let { Text(s.viewUiFirstSeriesCount(it), color = ink, style = textStyle) }
        plot.clippedPoints?.let { Text(s.viewUiFirstPoints(it), color = ink, style = textStyle) }
    }
}

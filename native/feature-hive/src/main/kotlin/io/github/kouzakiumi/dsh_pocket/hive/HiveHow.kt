package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The two illustrations in 2.3.25 hive_how.dart, including direction and fill on selection. */
@Composable
internal fun RowScope.HiveHow(each: Boolean, selected: Boolean, enabled: Boolean, s: L10n, choose: () -> Unit) {
    val tint = rememberHiveCanvasTint()
    val colors = MaterialTheme.colorScheme
    val progress by animateFloatAsState(if (selected) 1f else 0f, tween(300), label = "HiveHow")
    Surface(
        selected = selected, onClick = choose, enabled = enabled,
        modifier = Modifier.weight(1f).testTag(if (each) "hive-work-each" else "hive-work-split"),
        shape = DshThemeTokens.style.cardShape(),
        color = if (selected) colors.primary.copy(alpha = .1f) else tint.plate,
        border = if (selected) BorderStroke(1.2.dp, colors.primary.copy(alpha = .55f))
            else BorderStroke(.5.dp, tint.rim),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Canvas(Modifier.fillMaxWidth().height(46.dp)) {
                val unit = minOf(size.width / 94f, size.height / 46f)
                val one = Offset(if (each) 78f else 14f, 23f) * unit
                val three = List(3) { i ->
                    val dx = if (i == 1) 14f else 0f
                    Offset((if (each) 10f else 70f) + dx, 9f + 14f * i) * unit
                }
                val rim = tint.ink.copy(alpha = .35f + .25f * progress)
                fun cell(at: Offset, radius: Float, fill: Float) {
                    val r = radius * unit
                    val path = Path().apply {
                        moveTo(at.x, at.y - r)
                        for (i in 1..5) {
                            val angle = i * PI / 3
                            lineTo(at.x + sin(angle).toFloat() * r, at.y - cos(angle).toFloat() * r)
                        }
                        close()
                    }
                    if (fill > 0f) clipPath(path) {
                        val height = 2f * r * fill
                        drawRect(tint.honey.copy(alpha = .35f + .65f * progress),
                            Offset(at.x - r, at.y + r - height), Size(2f * r, height))
                    }
                    drawPath(path, rim, style = Stroke(unit * 1.2f))
                }
                for (point in three) {
                    val from = if (each) point else one
                    val to = if (each) one else point
                    val direction = (to - from) / (to - from).getDistance().coerceAtLeast(1f)
                    val a = from + direction * (unit * if (each) 13f else 17f)
                    val b = to - direction * (unit * if (each) 17f else 13f)
                    drawLine(rim, a, b, unit)
                    drawLine(tint.honey.copy(alpha = progress), a, a + (b - a) * progress, 1.8f * unit, StrokeCap.Round)
                    cell(point, 9f, if (each) 1f else .18f + .3f * progress)
                }
                cell(one, 13f, if (each) progress else 1f - .82f * progress)
            }
            Spacer(Modifier.height(9.dp))
            Text(if (each) s.hiveHowEach else s.hiveHowSplit, style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold, color = if (selected) colors.primary else colors.onSurface)
            Text(if (each) s.hiveHowEachAbout else s.hiveHowSplitAbout, style = MaterialTheme.typography.bodySmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
        }
    }
}

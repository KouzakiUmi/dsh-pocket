package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** The attachment key remains the only touch target. Follow its circle, squircle or square clockwise from the top. */
@Composable
internal fun SessionContextRing(shape: Shape, modifier: Modifier) {
    val fraction = LocalSessionContextFraction.current
    var previous by remember { mutableDoubleStateOf(0.0) }
    SideEffect { if (fraction != null) previous = fraction }
    val target = fraction ?: previous
    val shown by animateFloatAsState(if (fraction == null) 0f else 1f, label = "context-visible")
    val part by animateFloatAsState(target.toFloat(), label = "context-window")
    val ink by animateColorAsState(contextTone(target), label = "context-tone")
    if (shown == 0f) return
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = .10f)
    Box(modifier.testTag("context-ring").drawWithCache {
        val width = 2.5.dp.toPx()
        val inset = width / 2
        val outline = shape.createOutline(size, layoutDirection, this)
        val radius = ((outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f) - inset
        val r = radius.coerceIn(0f, (size.minDimension / 2 - inset).coerceAtLeast(0f))
        val right = size.width - inset
        val bottom = size.height - inset
        val contour = Path().apply {
            moveTo(size.width / 2, inset)
            lineTo(right - r, inset)
            arcTo(Rect(right - 2 * r, inset, right, inset + 2 * r), -90f, 90f, false)
            lineTo(right, bottom - r)
            arcTo(Rect(right - 2 * r, bottom - 2 * r, right, bottom), 0f, 90f, false)
            lineTo(inset + r, bottom)
            arcTo(Rect(inset, bottom - 2 * r, inset + 2 * r, bottom), 90f, 90f, false)
            lineTo(inset, inset + r)
            arcTo(Rect(inset, inset, inset + 2 * r, inset + 2 * r), 180f, 90f, false)
            close()
        }
        val meter = PathMeasure().apply { setPath(contour, true) }
        val fill = Path()
        val style = Stroke(width, cap = StrokeCap.Round)
        onDrawBehind {
            drawPath(contour, track, alpha = shown, style = style)
            fill.reset()
            meter.getSegment(0f, meter.length * part.coerceIn(0f, 1f), fill, true)
            drawPath(fill, ink, alpha = shown, style = style)
        }
    })
}

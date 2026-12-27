package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import kotlin.math.abs
import kotlin.math.roundToInt

/** Collapse the figures before the list scrolls. Reopen only after the list reaches its top. */
internal class DetailHeaderScroll : NestedScrollConnection {
    var height by mutableIntStateOf(0)
        private set
    var offset by mutableFloatStateOf(0f)
        private set

    fun measure(pixels: Int) {
        height = pixels
        offset = offset.coerceAtMost(pixels.toFloat())
    }

    private fun consume(delta: Float): Offset {
        val start = offset
        offset = (start - delta).coerceIn(0f, height.toFloat())
        return Offset(0f, start - offset)
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
        if (available.y < 0) consume(available.y) else Offset.Zero

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (available.y > 0) consume(available.y) else Offset.Zero
}

internal fun Modifier.collapsingFigures(scroll: DetailHeaderScroll) = clipToBounds()
    .layout { measurable, constraints ->
        val child = measurable.measure(constraints)
        val hidden = scroll.offset.roundToInt().coerceAtMost(child.height)
        layout(child.width, child.height - hidden) { child.placeRelative(0, -hidden) }
    }
    .onSizeChanged { scroll.measure(it.height) }
    .graphicsLayer {
        alpha = (1f - scroll.offset / (scroll.height.coerceAtLeast(1) * .6f)).coerceIn(0f, 1f)
    }

internal fun Modifier.collapsedTitle(scroll: DetailHeaderScroll) = graphicsLayer {
    alpha = ((scroll.offset - scroll.height * .4f) / 20.dp.toPx()).coerceIn(0f, 1f)
    translationY = 6.dp.toPx() * (1f - alpha)
}

/** All destinations remain visible. The thumb follows the swipe even between settled pages. */
@Composable
internal fun DetailSegments(
    tabs: List<DetailTab>, pager: PagerState, strings: L10n, gutter: Dp, select: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .5f
    val label = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val inset = with(LocalDensity.current) { 8.dp.toPx() }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("detail-tabs")
        .padding(start = gutter, end = gutter, top = 4.dp, bottom = 12.dp)
        .height(36.dp).clip(CircleShape)
        .background(colors.onSurface.copy(alpha = if (dark) .07f else .06f)).padding(3.dp)) {
        val width = constraints.maxWidth.toFloat() / tabs.size
        val at = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, tabs.lastIndex.toFloat())
        Box(Modifier.offset { IntOffset((at * width).roundToInt(), 0) }
            .width(maxWidth / tabs.size).fillMaxHeight()
            .background(Color.White.copy(alpha = if (dark) .2f else 1f), CircleShape))
        Row(Modifier.fillMaxSize().selectableGroup()) {
            tabs.forEachIndexed { index, tab ->
                val distance = abs(at - index).coerceAtMost(1f)
                val selected = distance < .5f
                Box(Modifier.weight(1f).fillMaxHeight().testTag("detail-" + tab.name)
                    .selectable(selected, role = Role.Tab) { select(index) },
                    contentAlignment = Alignment.Center) {
                    val text = tab.label(strings)
                    val weight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                    val pixels = measurer.measure(text, label.copy(fontWeight = weight), maxLines = 1).size.width
                    val scale = ((width - inset) / pixels.coerceAtLeast(1)).coerceIn(.1f, 1f)
                    Text(text, style = label, fontWeight = weight, maxLines = 1, softWrap = false,
                        fontSize = label.fontSize * scale,
                        color = lerp(colors.onSurface, colors.onSurfaceVariant, distance))
                }
            }
        }
    }
}

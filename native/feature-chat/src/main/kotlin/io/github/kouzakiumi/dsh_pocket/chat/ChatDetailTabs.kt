package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import kotlin.math.abs

data class ChatDetailTab(val tag: String, val label: String, val glyph: Int)

/** Share the swipe indicator and hit areas across session, Agent and quick panels.
 * Keep type at the configured scale. Wide strips get icons, narrow strips can scroll. */
@Composable
fun ChatDetailTabs(
    tabs: List<ChatDetailTab>, selected: Int, modifier: Modifier = Modifier,
    position: Float = selected.toFloat(), select: (Int) -> Unit,
) {
    if (selected !in tabs.indices) return
    val scheme = MaterialTheme.colorScheme
    val style = DshThemeTokens.style
    val pill = DshThemeTokens.surfaces.pill
    val trackRadius = style.scaleRadius(15f)
    val track = DshShapeTokens.cornerShape(trackRadius, style = style.shapes.cornerStyle)
    val thumb = DshShapeTokens.cornerShape((trackRadius - 4f).coerceAtLeast(0f), style = style.shapes.cornerStyle)
    val label = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    val minWidths = remember(tabs, measure, label, density) {
        tabs.map { tab ->
            val pixels = measure.measure(tab.label, label, maxLines = 1, softWrap = false).size.width
            with(density) { maxOf(48.dp, pixels.toDp() + 12.dp) }
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth().clip(track).background(pill.fallbackFill)
        .border(style.borderWidth, pill.hairline, track)) {
        val minimum = minWidths.fold(0.dp) { sum, width -> sum + width }
        val icons = minimum + 22.dp * tabs.size <= maxWidth
        val extra = ((maxWidth - minimum) / tabs.size).coerceAtLeast(0.dp)
        val widths = minWidths.map { it + extra }
        val edges = widths.runningFold(0.dp) { offset, width -> offset + width }
        val scroll = rememberScrollState()
        val size = constraints.maxWidth
        LaunchedEffect(selected, edges, size, density) {
            val start = with(density) { edges[selected].roundToPx() }
            val end = with(density) { edges[selected + 1].roundToPx() }
            if (start < scroll.value || end > scroll.value + size) {
                scroll.scrollTo((start - ((size - end + start) / 2).coerceAtLeast(0)).coerceAtLeast(0))
            }
        }
        Box(Modifier.preferHorizontalChild().horizontalScroll(scroll)) {
            val at = position.coerceIn(0f, tabs.lastIndex.toFloat())
            val i = at.toInt()
            val next = (i + 1).coerceAtMost(tabs.lastIndex)
            val left = edges[i] + widths[i] * (at - i)
            val width = widths[i] + (widths[next] - widths[i]) * (at - i)
            Box(Modifier.matchParentSize()) {
                Box(Modifier.offset(x = left).width(width).fillMaxHeight().padding(4.dp)
                    .background(scheme.primaryContainer, thumb)
                    .border(style.borderWidth, scheme.primary.copy(alpha = .55f), thumb))
            }
            Row(Modifier.selectableGroup()) {
                tabs.forEachIndexed { index, tab ->
                    val tint = lerp(scheme.onPrimaryContainer, scheme.onSurfaceVariant, abs(at - index).coerceAtMost(1f))
                    Row(Modifier.width(widths[index]).heightIn(min = 48.dp).clip(thumb).testTag(tab.tag)
                        .selectable(selected == index, role = Role.Tab) { if (selected != index) select(index) }
                        .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
                        if (icons) ChatGlyph(tab.glyph, size = 17, color = tint)
                        Text(tab.label, style = label, maxLines = 1, softWrap = false, color = tint)
                    }
                }
            }
        }
    }
}

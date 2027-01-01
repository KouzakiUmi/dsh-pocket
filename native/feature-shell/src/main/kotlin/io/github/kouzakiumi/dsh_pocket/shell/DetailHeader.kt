package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatDetailTab
import io.github.kouzakiumi.dsh_pocket.chat.ChatDetailTabs
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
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

@Composable
internal fun DetailSegments(
    tabs: List<DetailTab>, pager: PagerState, strings: L10n, gutter: Dp, select: (Int) -> Unit,
) {
    val items = remember(tabs, strings) {
        tabs.map { tab ->
            ChatDetailTab("detail-" + tab.name, tab.label(strings), when (tab) {
                DetailTab.Trajectory -> 0xe0b0
                DetailTab.Changes -> 0xe091
                DetailTab.Files -> 0xe089
                DetailTab.Progress -> 0xe02a
                DetailTab.Context -> 0xe0c1
                DetailTab.Subagents -> 0xe0a3
                DetailTab.Jobs -> 0xe04d
                DetailTab.Plugins -> 0xe0a0
            })
        }
    }
    val page = pager.currentPage.coerceIn(0, items.lastIndex.coerceAtLeast(0))
    ChatDetailTabs(items, page,
        Modifier.testTag("detail-tabs").padding(horizontal = gutter, vertical = 4.dp),
        position = page + pager.currentPageOffsetFraction, select = select)
}

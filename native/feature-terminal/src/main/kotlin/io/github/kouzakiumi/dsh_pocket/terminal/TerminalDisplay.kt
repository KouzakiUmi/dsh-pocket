package io.github.kouzakiumi.dsh_pocket.terminal

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.FontResolver
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlin.math.ceil
import kotlinx.coroutines.delay

private val Background = Color(0xFF16181D)
private val Foreground = Color(0xFFE6E9F0)

private val Palette = longArrayOf(
    0xFF2E3440, 0xFFE06C75, 0xFF98C379, 0xFFE5C07B, 0xFF61AFEF, 0xFFC678DD, 0xFF56B6C2, 0xFFD0D4DC,
    0xFF636D83, 0xFFFF7A85, 0xFFB5E890, 0xFFFFD68A, 0xFF7CC5FF, 0xFFE293F7, 0xFF73D5E2, 0xFFFFFFFF,
)

/** xterm's 256 colours, or a 24-bit value. */
internal fun terminalColor(value: Int, fallback: Color): Color = when {
    value < 0 -> fallback
    value >= TermStyle.RGB -> Color(0xFF000000L or (value - TermStyle.RGB).toLong())
    value < 16 -> Color(Palette[value])
    value < 232 -> {
        val index = value - 16
        fun channel(step: Int) = if (step == 0) 0 else 55 + step * 40
        Color(channel(index / 36), channel(index / 6 % 6), channel(index % 6))
    }
    else -> (8 + (value - 232) * 10).let { Color(it, it, it) }
}

/** The same physical cell metrics drive painting, hit testing and the host's PTY size. */
private class TerminalGrid(fontSize: Float, face: Typeface) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = face
        fontFeatureSettings = FontResolver.MONO_DISABLE_LIGATURES
        textSize = fontSize
    }
    val width = paint.measureText("M").coerceAtLeast(1f)
    val proportional = paint.measureText("i") != width || paint.measureText("W") != width
    val height = ceil(maxOf(fontSize * 4 / 3, paint.descent() - paint.ascent())).coerceAtLeast(1f)
    val baseline = (height - paint.descent() - paint.ascent()) / 2
}

@Composable
private fun rememberTerminalGrid(fontSize: Double, family: FontFamily?): TerminalGrid {
    val px = with(LocalDensity.current) { fontSize.sp.toPx() }
    val resolver = LocalFontFamilyResolver.current
    val face by remember(resolver, family) { resolver.resolve(family ?: FontFamily.Monospace) }
    return remember(px, family, face) { TerminalGrid(px, face as? Typeface ?: Typeface.MONOSPACE) }
}

private fun DrawScope.drawLine(
    line: TermLine,
    grid: TerminalGrid,
    cursor: Int?,
    selected: IntRange?,
) {
    val paint = grid.paint
    var x = 0f
    for (run in line.runs) {
        val style = run.style
        val foreground = terminalColor(style.foreground, Foreground)
        val background = terminalColor(style.background, Background)
        val ink = if (style.inverse) background else foreground
        val paper = if (style.inverse) foreground else background
        val advance = run.columns * grid.width
        if (paper != Background) drawRect(paper, Offset(x, 0f), Size(advance, grid.height))
        paint.color = (if (style.dim) ink.copy(alpha = 0.6f) else ink).toArgb()
        paint.isFakeBoldText = style.bold
        paint.textSkewX = if (style.italic) -0.2f else 0f
        paint.isUnderlineText = style.underline
        paint.isStrikeThruText = style.strike
        // A fallback CJK or emoji font can have a different advance. Fit this cluster
        // to its reserved cells and always start the next run on the grid.
        paint.textScaleX = 1f
        if (grid.proportional && run.text.length == run.columns && run.text.all { it.code in 32..126 }) {
            // A pack can supply a proportional font. Do not let a whole ASCII run drift off-grid.
            for (i in run.text.indices) {
                paint.textScaleX = 1f
                val measured = paint.measureText(run.text, i, i + 1)
                if (measured > grid.width) paint.textScaleX = grid.width / measured
                drawContext.canvas.nativeCanvas.drawText(run.text, i, i + 1, x + i * grid.width, grid.baseline, paint)
            }
            x += advance
            continue
        } else if ((run.text.firstOrNull()?.code ?: 0) !in 32..126 || run.text.length != run.columns) {
            val measured = paint.measureText(run.text)
            if (measured > 0) paint.textScaleX = advance / measured
        }
        drawContext.canvas.nativeCanvas.drawText(run.text, x, grid.baseline, paint)
        x += advance
    }
    if (selected != null) {
        val from = selected.first * grid.width
        val to = if (selected.last == Int.MAX_VALUE) size.width else (selected.last + 1) * grid.width
        drawRect(Color(0x7861AFEF), Offset(from, 0f), Size((to - from).coerceAtLeast(0f), grid.height))
    }
    if (cursor != null) {
        val left = cursor * grid.width
        drawRect(Foreground.copy(alpha = 0.45f), Offset(left, 0f), Size(grid.width, grid.height))
        val bar = 1.dp.toPx()
        drawRect(Foreground, Offset(left, grid.height - bar), Size(grid.width, bar))
    }
}

@Composable
internal fun TerminalDisplay(
    state: TerminalUiState,
    list: LazyListState,
    family: FontFamily?,
    strings: L10n,
    actions: TerminalScreenActions,
    selection: TerminalSelection?,
    onSelection: (TerminalSelection?) -> Unit,
    onCopy: () -> Unit,
    onTap: () -> Unit,
    modifier: Modifier,
) {
    val density = LocalDensity.current
    val grid = rememberTerminalGrid(state.fontSize, family)
    val currentTap by rememberUpdatedState(onTap)
    val currentSelection by rememberUpdatedState(onSelection)
    val currentFont by rememberUpdatedState(state.fontSize)
    val onFontSize by rememberUpdatedState(actions.onFontSize)
    val lines = selection?.lines ?: state.lines
    val latestLines by rememberUpdatedState(lines)
    BoxWithConstraints(
        modifier.background(Background).testTag(TerminalTags.Surface)
            .pointerInput(state.generation) {
                // Observe before the scroll/selection handlers. Leave single-finger input
                // alone. Once pinching, the remaining finger may not trigger a keyboard tap.
                awaitEachGesture {
                    val minimum = 16.dp.toPx()
                    var initial = 0f
                    var font = 0.0
                    var pinched = false
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val down = event.changes.filter { it.pressed }
                        if (down.size >= 2) {
                            val span = (down[0].position - down[1].position).getDistance()
                            if (font == 0.0) {
                                currentSelection(null)
                                pinched = true
                                initial = span
                                font = currentFont
                            } else if (initial >= minimum) onFontSize(terminalPinchSize(font * span / initial))
                        } else font = 0.0
                        if (pinched) event.changes.forEach { it.consume() }
                    } while (down.isNotEmpty())
                }
            }.padding(horizontal = 8.dp),
    ) {
        val columns = (constraints.maxWidth / grid.width).toInt()
        val rows = (constraints.maxHeight / grid.height).toInt()
        LaunchedEffect(columns, rows, state.generation, grid) {
            if (columns < 2 || rows < 1) return@LaunchedEffect
            // An IME or split-screen transition changes height on every animation frame.
            delay(150)
            actions.onResize(columns, rows)
        }
        key(state.alternate) {
            val scroll = rememberScrollState()
            var follow by remember { mutableStateOf(true) }
            val dragging by list.interactionSource.collectIsDraggedAsState()
            LaunchedEffect(dragging, list.isScrollInProgress) {
                if (dragging) follow = false
                else if (!list.isScrollInProgress && !list.canScrollForward) follow = true
            }
            val info = state.current?.info
            val terminalColumns = info?.cols ?: columns
            val cursor = state.cursor?.takeIf { state.current?.phase == TerminalPhase.LIVE }
            val target = followRow(lines.size, info?.rows ?: rows, rows, cursor?.line)
            LaunchedEffect(lines.lastOrNull()?.id, target, rows, follow, selection == null) {
                if (follow && selection == null && !list.isScrollInProgress && target >= 0) {
                    list.scrollToItem(target)
                }
            }
            val available = constraints.maxWidth
            LaunchedEffect(cursor?.column, available, grid, follow, selection == null) {
                if (cursor == null || !follow || selection != null || scroll.isScrollInProgress) return@LaunchedEffect
                val left = (cursor.column * grid.width).toInt()
                val right = ceil((cursor.column + 1) * grid.width).toInt()
                if (left < scroll.value) scroll.scrollTo(left)
                else if (right > scroll.value + available) scroll.scrollTo(right - available)
            }
            val contentWidth = maxOf(maxWidth, with(density) { ceil(grid.width * terminalColumns).toDp() })
            val rowHeight = with(density) { grid.height.toDp() }
            Box(Modifier.fillMaxSize().horizontalScroll(scroll)) {
                LazyColumn(
                    modifier = Modifier.width(contentWidth).fillMaxHeight().testTag(TerminalTags.History)
                        .pointerInput(Unit) { detectTapGestures { currentTap() } }
                        .pointerInput(grid) {
                            var range: TerminalSelection? = null
                            fun point(offset: Offset, count: Int): GridPoint {
                                val row = list.firstVisibleItemIndex +
                                    ((offset.y + list.firstVisibleItemScrollOffset) / grid.height).toInt()
                                return GridPoint(
                                    row.coerceIn(0, count - 1),
                                    (offset.x / grid.width).toInt().coerceAtLeast(0),
                                )
                            }
                            detectDragGesturesAfterLongPress(
                                onDragStart = { position ->
                                    val snapshot = latestLines
                                    if (snapshot.isNotEmpty()) {
                                        range = TerminalSelection(snapshot, point(position, snapshot.size))
                                        currentSelection(range)
                                    }
                                },
                                onDrag = { change, _ ->
                                    range?.let {
                                        currentSelection(
                                            TerminalSelection(it.lines, it.anchor, point(change.position, it.lines.size)),
                                        )
                                    }
                                },
                                onDragEnd = { range = null },
                                onDragCancel = { range = null },
                            )
                        },
                    state = list,
                ) {
                    items(lines.size, key = { index -> lines[index].id.takeIf { it > 0 } ?: -1L - index }) { index ->
                        val line = lines[index]
                        val caret = cursor?.takeIf { it.line == index && selection == null }?.column
                        val range = selection?.range(index)
                        val tag = if (caret == null) Modifier else Modifier.testTag(TerminalTags.Cursor)
                        Canvas(
                            tag.fillMaxWidth().height(rowHeight).semantics { text = AnnotatedString(line.text) },
                        ) { drawLine(line, grid, caret, range) }
                    }
                }
            }
            if (selection != null) {
                for (first in listOf(true, false)) {
                    val point = if (first) selection.start else selection.end
                    val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == point.row } ?: continue
                    val x = grid.width * (point.column + if (first) 0 else 1) - scroll.value
                    if (x !in 0f..available.toFloat()) continue
                    val y = item.offset + if (first) 0f else grid.height
                    key(first) {
                        SelectionHandle(selection, first, grid, x, y, available, constraints.maxHeight, strings, onSelection)
                    }
                }
            }
            if (selection != null || !follow) {
                val nearBottom = selection != null && list.layoutInfo.visibleItemsInfo.any {
                    it.index == selection.end.row && it.offset + it.size > constraints.maxHeight - with(density) { 64.dp.roundToPx() }
                }
                Row(
                    Modifier.align(if (nearBottom) Alignment.TopEnd else Alignment.BottomEnd).padding(4.dp)
                        .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.medium),
                ) {
                    if (selection != null) {
                        TextButton(onCopy) { Text(strings.commonCopy) }
                        TextButton({ onSelection(null) }) { Text(strings.commonCancel) }
                    } else {
                        TextButton({ follow = true }, Modifier.testTag(TerminalTags.Bottom)) {
                            Text(strings.chatBackToBottom)
                        }
                    }
                }
            }
        }
    }
}

/** Draw over the viewport so a handle can extend past its row without being clipped by LazyColumn. */
@Composable
private fun SelectionHandle(
    selection: TerminalSelection, first: Boolean, grid: TerminalGrid, x: Float, y: Float,
    width: Int, height: Int, strings: L10n, onSelection: (TerminalSelection) -> Unit,
) {
    val latest by rememberUpdatedState(selection)
    val update by rememberUpdatedState(onSelection)
    val description = if (first) strings.terminalSelectionStart else strings.terminalSelectionEnd
    val handleSize = with(LocalDensity.current) { 36.dp.roundToPx() }
    val left = (x - handleSize / 2).roundToInt().coerceIn(0, (width - handleSize).coerceAtLeast(0))
    val top = (y - if (first) handleSize * .75f else handleSize * .25f).roundToInt().coerceIn(0, (height - handleSize).coerceAtLeast(0))
    Canvas(Modifier.offset { IntOffset(left, top) }.size(36.dp)
        .testTag(if (first) TerminalTags.SelectionStart else TerminalTags.SelectionEnd)
        .semantics { contentDescription = description }
        .pointerInput(grid, first) {
            var origin = latest
            var delta = Offset.Zero
            detectDragGestures(onDragStart = { origin = latest; delta = Offset.Zero }) { change, amount ->
                change.consume()
                delta += amount
                val base = if (first) origin.start else origin.end
                val point = GridPoint(base.row + (delta.y / grid.height).roundToInt(),
                    base.column + (delta.x / grid.width).roundToInt())
                update(origin.adjust(first, point))
            }
        }) {
        val radius = 6.dp.toPx()
        val edge = Offset(x - left, y - top)
        val center = Offset(edge.x.coerceIn(radius, handleSize.toFloat() - radius),
            (edge.y + if (first) -radius else radius).coerceIn(radius, handleSize.toFloat() - radius))
        val color = Color(0xFF8AC5FF)
        drawLine(color, edge, center, strokeWidth = 2.dp.toPx())
        drawCircle(color, radius, center)
    }
}

package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil

/** Keep the opened values fixed even when a plugin updates its inline view during a read. */
@Composable
internal fun VisualFigure(part: ReplyPart, title: String?, s: L10n) {
    var opened by remember { mutableStateOf<Pair<ReplyPart, String?>?>(null) }
    val expands = part.expands()
    Box(Modifier.fillMaxWidth()) {
        VisualPieceActions(part, title, s, if (expands) ({ opened = part to title }) else null,
            Modifier.padding(top = if (expands) 28.dp else 0.dp)) {
            when (part) {
                is ReplyPart.Chart -> ReplyChart(part, s)
                is ReplyPlot -> PlotFigure(part, s)
                is ReplyGraph -> DetailFigure(part, s)
                is ReplyPart.Table -> FigureTable(part, s)
                else -> Unit
            }
        }
        if (expands) Box(Modifier.align(Alignment.TopEnd).size(44.dp)
            .clickable(role = Role.Button) { opened = part to title }, contentAlignment = Alignment.TopEnd) {
            val surfaces = DshThemeTokens.surfaces
            Surface(Modifier.size(26.dp), shape = MaterialTheme.shapes.extraLarge,
                color = surfaces.pill.effectiveFill(surfaces.blurEnabled)) {
                Box(contentAlignment = Alignment.Center) { ChatGlyph(0xe0bf, s.viewFullOpen, size = 14) }
            }
        }
    }
    opened?.let { (node, heading) ->
        Dialog(onDismissRequest = { opened = null },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Surface(Modifier.fillMaxSize().testTag("dsh-ui-fullscreen")) {
                Column(Modifier.safeDrawingPadding()) {
                    FigureHeader(node, heading, s) { opened = null }
                    when (node) {
                        is ReplyPart.Table -> FigureTable(node, s, full = true)
                        is ReplyPlot, is ReplyGraph -> BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                            val height = maxOf(180.dp, maxHeight * .66f)
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                if (node is ReplyPlot) PlotFigure(node, s, fullHeight = height)
                                if (node is ReplyGraph) DetailFigure(node, s, fullHeight = height)
                            }
                        }
                        is ReplyPart.Chart -> BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                            val height = maxOf(220.dp, maxHeight * .66f)
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                ReplyChart(node, s, fullHeight = height)
                            }
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.figureExport(node: ReplyPart, title: String?, s: L10n): ((Boolean) -> Unit)? {
    val actions = LocalVisualImageActions.current ?: return null
    val layer = rememberGraphicsLayer()
    var pending by remember(node, title) { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    fun export(save: Boolean) {
        if (pending != null) return
        actions.deliver(save) {
            val ready = CompletableDeferred<Unit>()
            pending = ready
            try {
                checkNotNull(withTimeoutOrNull(5000) { ready.await() })
                layer.toImageBitmap()
            } finally {
                pending = null
            }
        }
    }
    pending?.let { ready ->
        Box(Modifier.matchParentSize()) {
            DisposableEffect(ready) { onDispose { ready.cancel() } }
            // Render a complete copy only after the user chooses save or share. It has no
            // toolbar, expansion key or scroll offsets, and never enters the screen contents.
            val width = if (node is ReplyPart.Table) maxOf(360.dp, 168.dp * node.columns.size) else 400.dp
            val context = LocalContext.current
            val appName = remember(context) { context.applicationInfo.loadLabel(context.packageManager).toString() }
            Column(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).width(width + 40.dp)
                .clearAndSetSemantics { }
                .drawWithContent {
                    val ratio = minOf(3f / density, 4096f / size.maxDimension)
                    val pixels = IntSize(ceil(size.width * ratio).toInt(), ceil(size.height * ratio).toInt())
                    layer.record(size = pixels) {
                        scale(ratio, pivot = Offset.Zero) { this@drawWithContent.drawContent() }
                    }
                    ready.complete(Unit)
                }
                .background(MaterialTheme.colorScheme.surface).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!title.isNullOrBlank()) Text(title, style = MaterialTheme.typography.titleMedium)
                when (node) {
                    is ReplyPart.Table -> FigureTable(node, s, capture = true)
                    is ReplyPart.Chart -> ReplyChart(node, s, capture = true)
                    is ReplyPlot -> PlotFigure(node, s, capture = true)
                    is ReplyGraph -> DetailFigure(node, s, capture = true)
                    else -> Unit
                }
                Text(appName, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    return ::export
}

@Composable
private fun FigureHeader(node: ReplyPart, title: String?, s: L10n, close: () -> Unit) {
    val name = title ?: when {
        node is ReplyPart.Table -> s.viewFullTable
        node is ReplyPlot && !node.scatter -> s.viewFullPlot
        else -> s.viewFullChart
    }
    Box(Modifier.fillMaxWidth().height(56.dp)) {
        val export = figureExport(node, title, s)
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = close) { ChatGlyph(0xe002, s.commonClose) }
            Text(title.orEmpty(), Modifier.weight(1f).semantics { contentDescription = name }, maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            if (export != null) {
                IconButton(onClick = { export(true) }) { ChatGlyph(0xe02d, s.chatSaveToPhotos) }
                IconButton(onClick = { export(false) }) { ChatGlyph(0xe020, s.viewCardShareImage) }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FigureTable(table: ReplyPart.Table, s: L10n, full: Boolean = false, capture: Boolean = false) {
    val head = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium)
    val body = MaterialTheme.typography.bodyMedium
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    BoxWithConstraints(if (full) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
        val available = maxWidth
        val widths = remember(table, available, head, body, measure, density, full, capture) {
            val natural = table.columns.mapIndexed { i, label ->
                if (capture) available / table.columns.size else with(density) {
                    var widest = measure.measure(AnnotatedString(label), style = head, softWrap = false).size.width
                    table.rows.forEach { row ->
                        widest = maxOf(widest, measure.measure(AnnotatedString(row[i]), style = body, softWrap = false).size.width)
                    }
                    val limit = when {
                        !full -> 200.dp
                        i == 0 -> maxOf(64.dp, available * .4f)
                        else -> 264.dp
                    }
                    (widest.toDp() + 24.dp).coerceIn(64.dp, limit)
                }
            }
            val room = (available - natural.fold(0.dp) { total, width -> total + width }).coerceAtLeast(0.dp)
            natural.map { it + room / natural.size }
        }
        val totalWidth = widths.fold(0.dp) { total, width -> total + width }
        @Composable
        fun line(cells: List<String>, header: Boolean = false) {
            val color = if (header) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface
            Row(Modifier.width(totalWidth).height(IntrinsicSize.Min)) {
                cells.forEachIndexed { i, text ->
                    val fixed = if (full && i == 0) Modifier.zIndex(1f).offset { IntOffset(scroll.value, 0) }
                        .background(color) else Modifier
                    Text(text, Modifier.width(widths[i]).fillMaxHeight().then(fixed).padding(horizontal = 12.dp, vertical = 8.dp),
                        style = if (header) head else body, textAlign = if (i in table.right) TextAlign.End else TextAlign.Start)
                }
            }
        }
        @Composable
        fun note() {
            val notes = listOfNotNull(if (table.trimmedColumns) s.plugViewFirstColumns(8) else null,
                if (table.trimmedRows) s.plugViewFirstRows(50) else null)
            if (notes.isNotEmpty()) Text(s.viewUiTruncated(notes.joinToString(s.viewListSeparator)),
                style = MaterialTheme.typography.bodySmall)
        }
        val pan = if (capture) Modifier else Modifier.preferHorizontalChild().horizontalScroll(scroll)
        Box(pan) {
            if (full) {
                LazyColumn(Modifier.width(totalWidth).fillMaxHeight().testTag("dsh-ui-table-full")) {
                    stickyHeader {
                        Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
                            line(table.columns, true)
                            HorizontalDivider()
                        }
                    }
                    items(table.rows) { line(it) }
                    item { note() }
                }
            } else {
                Column(Modifier.width(totalWidth)) {
                    line(table.columns, true)
                    HorizontalDivider()
                    table.rows.forEach { line(it) }
                    note()
                }
            }
        }
    }
}

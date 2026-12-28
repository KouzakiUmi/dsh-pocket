package io.github.kouzakiumi.dsh_pocket.chat

import android.view.WindowManager.LayoutParams.FLAG_SECURE
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** Flutter kept the wrap choice across visits for the lifetime of the process. */
private var diffWrap = true

internal class ChatDiffSelection(val files: List<ChatFileChange>, val index: Int)

/** Standalone transcripts keep their reading position behind the same pager as the main chat. */
@Composable
internal fun rememberTimelineDiff(owner: Any, strings: L10n, current: (() -> Boolean)?): (ChatDiffSelection) -> Unit = key(owner) {
    var selection by remember { mutableStateOf<ChatDiffSelection?>(null) }
    val active by rememberUpdatedState(current)
    val scope = rememberCoroutineScope()
    selection?.let { diff ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { selection = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false, securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn)) {
            ChatFileDiff(diff.files, diff.index, strings) { selection = null }
        }
    }
    remember { { diff: ChatDiffSelection -> if (scope.isActive && active?.invoke() != false) selection = diff } }
}

/** A snapshot of the selected tool result. Paths are labels, never read requests. */
@Composable
internal fun ChatFileDiff(change: ChatFileChange, strings: L10n, onClose: () -> Unit) {
    ChatFileDiff(listOf(change), 0, strings, onClose = onClose)
}

@Composable
internal fun ChatFileDiff(
    changes: List<ChatFileChange>, initialIndex: Int, strings: L10n,
    title: String = strings.activityDiffTitle, onClose: () -> Unit,
) {
    if (changes.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val pager = rememberPagerState(initialPage = initialIndex.coerceIn(changes.indices)) { changes.size }
    val change = changes[pager.currentPage]
    val scope = rememberCoroutineScope()
    val summary = remember(changes, strings) {
        buildList {
            add(strings.activityDiffFileCount(changes.size.toLong()))
            if (changes.all { it.added != null && it.removed != null }) {
                add("+" + changes.sumOf { it.added!!.toLong() } + " −" + changes.sumOf { it.removed!!.toLong() })
            }
        }.joinToString(" · ")
    }
    val colors = DshThemeTokens.colors
    val code = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall.copy(
        fontSize = 13.sp, lineHeight = 19.sp,
    ))
    val patch = remember(change) { change.unifiedPatch() }
    var wrap by remember { mutableStateOf(diffWrap) }
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    fun copy(text: String, notice: String) {
        val result = try {
            clipboard.setText(AnnotatedString(text))
            notice
        } catch (_: RuntimeException) {
            strings.commonFailedTryAgain
        }
        Toast.makeText(context, result, Toast.LENGTH_SHORT).show()
    }

    BackHandler(onBack = onClose)
    val window = LocalActivity.current?.window
    if (window == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    DisposableEffect(window) {
        val added = (window.attributes.flags and FLAG_SECURE) == 0
        if (added) window.addFlags(FLAG_SECURE)
        onDispose { if (added) window.clearFlags(FLAG_SECURE) }
    }

    Surface(Modifier.fillMaxSize().testTag("chat-file-diff")) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(DshIcons.Close, strings.commonClose) }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(summary, style = MaterialTheme.typography.labelSmall, color = colors.textTertiary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { wrap = !wrap; diffWrap = wrap }, modifier = Modifier.testTag("diff-wrap")) {
                    Icon(MarkdownIcons.WrapText, if (wrap) strings.activityDiffNoWrap else strings.activityDiffWrap,
                        tint = if (wrap) MaterialTheme.colorScheme.primary else colors.textTertiary)
                }
                if (patch != null) IconButton(onClick = { copy(patch, strings.activityDiffCopied) }) {
                    Icon(MarkdownIcons.Copy, strings.activityDiffCopy)
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val detailsHeight = maxHeight * .55f
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxWidth().heightIn(max = detailsHeight).verticalScroll(rememberScrollState())) {
                        if (changes.size > 1) {
                            val tabs = rememberLazyListState(initialFirstVisibleItemIndex = pager.currentPage)
                            LaunchedEffect(pager.currentPage) {
                                val page = pager.currentPage
                                val info = tabs.layoutInfo
                                val tab = info.visibleItemsInfo.firstOrNull { it.index == page }
                                if (tab == null || tab.offset < 0 || tab.offset + tab.size > info.viewportEndOffset) {
                                    tabs.animateScrollToItem(page)
                                }
                            }
                            LazyRow(Modifier.fillMaxWidth(), state = tabs, contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(changes) { index, file ->
                                    val label = if (file.added != null && file.removed != null)
                                        strings.activityDiffFileSemantics(file.path, file.added.toLong(), file.removed.toLong())
                                    else file.path + " · " + strings.alpha4NoPatchHunks
                                    FilterChip(selected = pager.currentPage == index,
                                        onClick = { scope.launch { pager.animateScrollToPage(index) } },
                                        shape = DshThemeTokens.style.pillShape(32f),
                                        modifier = Modifier.testTag("diff-file-$index").semantics { contentDescription = label },
                                        label = {
                                            Text(file.path.substringAfterLast('/').substringAfterLast('\\'), Modifier.widthIn(max = 184.dp),
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (file.added != null && file.removed != null) {
                                                Text(" +${file.added}", color = colors.diffAddFg)
                                                Text(" −${file.removed}", color = colors.diffDelFg)
                                            }
                                        })
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                SelectionContainer {
                                    Text(change.path, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                                        overflow = TextOverflow.Ellipsis)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    change.added?.let { Text("+$it", style = code, color = colors.diffAddFg) }
                                    change.removed?.let { Text("−$it", style = code, color = colors.diffDelFg) }
                                    val edits = change.hunks.lastOrNull()?.edit ?: 1
                                    val facts = buildList {
                                        if (change.created) add(strings.activityDiffNewFile)
                                        else if (change.deleted) add(strings.alpha4PatchDeleted)
                                        else if (edits > 1) add(strings.activityDiffEditCount(edits.toLong()))
                                        if (!change.created && change.hunks.none { it.newStart != null }) add(strings.activityDiffUnknownLines)
                                    }
                                    Text(facts.joinToString(" · "), style = MaterialTheme.typography.labelSmall,
                                        color = colors.textTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            TextButton(onClick = { copy(change.path, strings.chatPathCopied) },
                                shape = DshThemeTokens.style.pillShape(40f)) {
                                Text(strings.activityDiffCopyPath)
                            }
                        }
                        val notice = when {
                            change.hunks.any { it.limited } -> strings.viewUiTextTruncated
                            change.added == null && change.hunks.any { it.rows.isNotEmpty() } -> strings.alpha4SomePatchHunks
                            change.added == null -> strings.alpha4NoPatchHunks
                            patch == null && change.hunks.all { it.rows.isEmpty() } -> strings.activityDiffEmpty
                            else -> null
                        }
                        if (notice != null) Text(notice, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                    }
                    HorizontalPager(state = pager, userScrollEnabled = wrap,
                        modifier = Modifier.weight(1f).fillMaxWidth().testTag("diff-pages")) { page ->
                        DiffBody(changes[page], strings, wrap)
                    }
                }
            }
        }
    }
}

private data class NumberedRow(val text: String, val old: Int?, val new: Int?)

private fun ChatFileHunk.numbered(): List<NumberedRow> {
    var old = oldStart
    var new = newStart
    return rows.map { text ->
        val before = if (text.startsWith('+')) null else old
        val after = if (text.startsWith('-')) null else new
        if (before != null) old = before + 1
        if (after != null) new = after + 1
        NumberedRow(text, before, after)
    }
}

@Composable
private fun DiffBody(change: ChatFileChange, strings: L10n, wrap: Boolean) {
    val colors = DshThemeTokens.colors
    val code = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall.copy(
        fontSize = 13.sp, lineHeight = 19.sp,
    ))
    val groups = remember(change) { change.hunks.groupBy { it.edit } }
    val lines = remember(change) { change.hunks.map { it.numbered() } }
    val gutter = remember(lines) {
        lines.maxOfOrNull { block -> block.maxOfOrNull { maxOf(it.old ?: 0, it.new ?: 0) } ?: 0 } ?: 0
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.codeWellBg)) {
        val rowWidth = Modifier.widthIn(min = maxWidth)
        val horizontal = rememberScrollState()
        LazyColumn(Modifier.fillMaxSize().then(if (wrap) Modifier else Modifier.horizontalScroll(horizontal))) {
            change.hunks.forEachIndexed { index, hunk ->
                val group = groups.getValue(hunk.edit)
                val header = buildList {
                    if (groups.size > 1) add(strings.activityDiffEditNumber(hunk.edit.toLong()))
                    if (group.size > 1) add(strings.activityDiffHunkNumber(group.indexOfFirst { it === hunk } + 1L))
                    if (hunk.newStart != null && !change.created) add(strings.activityDiffFromLine(hunk.newStart.toLong()))
                }
                if (header.isNotEmpty()) item {
                    Text(header.joinToString(" · "),
                        rowWidth.background(colors.codeWellHeader).padding(horizontal = 12.dp, vertical = 6.dp),
                        style = code, color = colors.diffHunkFg)
                }
                hunk.preview?.let { preview ->
                    item {
                        Text(preview, rowWidth.padding(12.dp), softWrap = wrap, style = code,
                            color = colors.codeWellFg, maxLines = 24, overflow = TextOverflow.Ellipsis)
                    }
                }
                items(lines[index].size) { rowIndex ->
                    val line = lines[index][rowIndex]
                    val (background, foreground) = when (line.text.firstOrNull()) {
                        '+' -> colors.diffAddBg to colors.diffAddFg
                        '-' -> colors.diffDelBg to colors.diffDelFg
                        else -> colors.codeWellBg to colors.codeWellFg
                    }
                    Row(rowWidth.background(background).padding(horizontal = 10.dp, vertical = 1.dp)) {
                        if (gutter > 0) {
                            val width = gutter.toString().length
                            for (number in listOf(line.old, line.new)) {
                                Text(number?.toString().orEmpty().padStart(width), Modifier.padding(end = 8.dp),
                                    color = colors.lineNumberFg, style = code, maxLines = 1, textAlign = TextAlign.End)
                            }
                        }
                        SelectionContainer {
                            Text(line.text, softWrap = wrap, color = foreground, style = code)
                        }
                    }
                }
            }
        }
    }
}

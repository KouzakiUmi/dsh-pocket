package io.github.kouzakiumi.dsh_pocket.shell

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.flow.Flow

internal fun filterEngineLog(all: List<String>, query: String?): List<String> {
    val term = query?.trim().orEmpty()
    return if (term.isBlank()) all else all.filter { it.contains(term, ignoreCase = true) }
}

// The diagnostic stream publishes a bounded, redacted tail without sequence numbers.
// Match the previous suffix to the new prefix as in log_view.dart, including repeated lines.
private fun retainedLines(previous: List<String>, next: List<String>): Int {
    if (previous.isEmpty() || next.isEmpty()) return 0
    val prefix = IntArray(next.size)
    fun advance(count: Int, line: String): Int {
        var matched = count
        while (matched > 0 && (matched == next.size || next[matched] != line)) matched = prefix[matched - 1]
        return if (next[matched] == line) matched + 1 else matched
    }
    for (i in 1 until next.size) prefix[i] = advance(prefix[i - 1], next[i])
    return previous.fold(0, ::advance)
}

internal class EngineLogWindow(val lines: List<String> = emptyList(), private val firstKey: Long = 0L) {
    fun update(next: List<String>) = EngineLogWindow(next, firstKey + lines.size - retainedLines(lines, next))

    // Reverse layout puts the newest row at index zero. Text alone is not a unique key.
    fun keyAt(index: Int): Long = firstKey + lines.lastIndex - index

    fun indexOf(key: Long): Int =
        if (lines.isEmpty()) 0 else (keyAt(0) - key).coerceIn(0L, lines.lastIndex.toLong()).toInt()
}

/** Let the list handle a drag first. Its edges must not fling the enclosing page or sheet. */
internal class SettingsListBoundary(private val state: LazyListState) : NestedScrollConnection {
    private val scrollable get() = state.canScrollBackward || state.canScrollForward

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (scrollable) Offset(0f, available.y) else Offset.Zero

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (scrollable) Velocity(0f, available.y) else Velocity.Zero
}

@Composable
private fun EngineLogLines(rows: List<String>) {
    val list = rememberLazyListState()
    val boundary = remember(list) { SettingsListBoundary(list) }
    var applied by remember { mutableStateOf(EngineLogWindow()) }
    val window = remember(rows) { applied.update(rows) }
    SideEffect {
        if (applied !== window) {
            // Save the anchor before the next measure. Stable keys retain the selection and
            // handle updates during a gesture without requestScrollToItem cancelling the drag.
            if (applied.lines.isNotEmpty() && !list.isScrollInProgress) {
                val index = list.firstVisibleItemIndex
                val offset = list.firstVisibleItemScrollOffset
                if (index == 0 && offset == 0) {
                    list.requestScrollToItem(0)
                } else {
                    list.requestScrollToItem(window.indexOf(applied.keyAt(index)), offset)
                }
            }
            applied = window
        }
    }
    val logStyle = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall.copy(lineHeight = 17.sp))
    SelectionContainer {
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("engine-log-lines").nestedScroll(boundary),
            state = list, reverseLayout = true, contentPadding = PaddingValues(end = 11.dp),
        ) {
            items(rows.size, key = { window.keyAt(it) }) { index ->
                Text(rows[rows.lastIndex - index], style = logStyle)
            }
        }
    }
}

@Composable
internal fun EngineLogCard(host: EngineRepairHost, strings: L10n) {
    val flow = remember(host) { host.engineLogs() }
    EngineLogCard(flow, strings)
}

@Composable
internal fun EngineLogCard(logs: Flow<List<String>>, s: L10n) {
    val all by key(logs) { logs.collectAsStateWithLifecycle(initialValue = emptyList()) }
    val context = LocalContext.current
    var query by remember(logs) { mutableStateOf<String?>(null) }
    val rows = remember(all, query) { filterEngineLog(all, query) }
    val height = (LocalConfiguration.current.screenHeightDp * .42f).coerceIn(260f, 520f).dp
    val foreground = Color(0xffe4e8ef)
    val faint = foreground.copy(alpha = .68f)
    fun export(share: Boolean) {
        val text = all.joinToString("\n")
        val ok = runCatching {
            if (share) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, s.phoneLogShareTitle).putExtra(Intent.EXTRA_TEXT, text)
                context.startActivity(Intent.createChooser(send, s.phoneLogShareTitle))
            } else {
                checkNotNull(context.getSystemService(ClipboardManager::class.java))
                    .setPrimaryClip(ClipData.newPlainText(s.phoneLogShareTitle, text))
            }
        }.isSuccess
        if (!ok || !share) Toast.makeText(context,
            if (ok) s.phoneLogCopiedLines(all.size.toLong()) else s.commonFailedTryAgain, Toast.LENGTH_SHORT).show()
    }
    Surface(Modifier.fillMaxWidth().height(height).testTag("engine-log-card"),
        color = Color(0xff14171e), contentColor = foreground, shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(start = 16.dp, end = 5.dp, top = 6.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val value = query
                if (value != null) {
                    val focus = remember { FocusRequester() }
                    BasicTextField(value, { query = it.take(256) },
                        Modifier.weight(1f).focusRequester(focus).testTag("engine-log-filter"),
                        singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = foreground),
                        cursorBrush = SolidColor(foreground), decorationBox = { field ->
                            if (value.isEmpty()) Text(s.remoteForumSearch, color = faint)
                            field()
                        })
                    LaunchedEffect(focus) { focus.requestFocus() }
                    IconButton({ query = null }, Modifier.testTag("engine-log-close")) {
                        ChatGlyph(0xe002, s.commonClose, 18, foreground)
                    }
                } else {
                    Text(s.phoneEngineLogs, style = MaterialTheme.typography.titleSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(s.phoneLogLineCount(all.size.toLong()), style = MaterialTheme.typography.labelSmall, color = faint)
                    IconButton({ query = "" }, Modifier.testTag("engine-log-search")) {
                        ChatGlyph(0xe03a, s.remoteForumSearch, 18, foreground)
                    }
                    IconButton({ export(false) }, Modifier.testTag("engine-log-copy"), enabled = all.isNotEmpty()) {
                        ChatGlyph(0xe01e, s.phoneLogCopyAll, 18, if (all.isEmpty()) faint else foreground)
                    }
                    IconButton({ export(true) }, enabled = all.isNotEmpty()) {
                        ChatGlyph(0xe020, s.commonShare, 18, if (all.isEmpty()) faint else foreground)
                    }
                }
            }
            if (rows.isEmpty()) Text(if (query.isNullOrBlank()) s.phoneLogEmpty else s.commonNoResults, color = faint)
            else key(logs, query?.trim().orEmpty()) { EngineLogLines(rows) }
        }
    }
}

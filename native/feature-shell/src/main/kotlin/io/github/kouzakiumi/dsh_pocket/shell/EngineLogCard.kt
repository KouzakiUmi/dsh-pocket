package io.github.kouzakiumi.dsh_pocket.shell

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.flow.Flow

internal fun filterEngineLog(all: List<String>, query: String?): List<String> {
    val term = query?.trim().orEmpty()
    return if (term.isBlank()) all else all.filter { it.contains(term, ignoreCase = true) }
}

@Composable
internal fun EngineLogCard(host: EngineRepairHost, strings: L10n) {
    val flow = remember(host) { host.engineLogs() }
    EngineLogCard(flow, strings)
}

@Composable
internal fun EngineLogCard(logs: Flow<List<String>>, s: L10n) {
    val all by logs.collectAsStateWithLifecycle(initialValue = emptyList())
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
                    IconButton({ export(false) }, enabled = all.isNotEmpty()) {
                        ChatGlyph(0xe01e, s.phoneLogCopyAll, 18, if (all.isEmpty()) faint else foreground)
                    }
                    IconButton({ export(true) }, enabled = all.isNotEmpty()) {
                        ChatGlyph(0xe020, s.commonShare, 18, if (all.isEmpty()) faint else foreground)
                    }
                }
            }
            if (rows.isEmpty()) Text(if (query.isNullOrBlank()) s.phoneLogEmpty else s.commonNoResults, color = faint)
            else SelectionContainer {
                LazyColumn(Modifier.fillMaxSize().padding(end = 11.dp), reverseLayout = true) {
                    items(rows.size) { index ->
                        Text(rows[rows.lastIndex - index], fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
            }
        }
    }
}

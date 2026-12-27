package io.github.kouzakiumi.dsh_pocket.chat

import android.widget.Toast
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SessionOutput private constructor(
    val plain: String, val document: SessionOutputText.Document,
) {
    companion object {
        fun prepare(source: String, ansi: Boolean): SessionOutput {
            // Mask after removing controls: colour sequences can split a token or a key block.
            val visible = if (ansi) SessionOutputText.stripAnsi(source) else source
            val masked = chatMaskedText(visible)
            val coloured = ansi && visible == masked
            return SessionOutput(masked, SessionOutputText.prepare(if (coloured) source else masked, coloured))
        }
    }

    override fun toString() = "SessionOutput(${document.rowCount} rows)"
}

@Composable
internal fun SessionOutputBlock(
    title: String, text: String, s: L10n, ansi: Boolean = true, error: Boolean = false,
    firstLine: Int? = null, prose: Boolean = false,
) {
    val prepared by produceState<SessionOutput?>(null, text, ansi) {
        value = null
        value = withContext(Dispatchers.Default) { SessionOutput.prepare(text, ansi) }
    }
    val output = prepared
    if (output == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val doc = output.document
    val colors = DshThemeTokens.colors
    val color = when {
        error -> colors.danger
        prose -> MaterialTheme.colorScheme.onSurface
        else -> colors.codeWellFg
    }
    val style = if (prose) MaterialTheme.typography.bodyMedium
        else DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall)
    val palette = remember(colors.ansi) { colors.ansi.map { it.toArgb() }.toIntArray() }
    val numbers = remember(s) { NumberFormat.getIntegerInstance(Locale.forLanguageTag(s.locale.tag)) }
    val summary = s.chatOutputSummary(doc.lines.toLong(), numbers.format(doc.lines), numbers.format(doc.chars))
    var full by remember(output) { mutableStateOf(false) }
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    fun copy() {
        val label = try {
            clipboard.setText(AnnotatedString(output.plain))
            s.chatOutputCopied
        } catch (_: RuntimeException) { s.commonFailedTryAgain }
        Toast.makeText(context, label, Toast.LENGTH_SHORT).show()
    }

    val row: @Composable (Int) -> Unit = { index ->
        val line = remember(doc, index, color, palette) { doc.renderRow(index, color.toArgb(), palette) }
        Row(Modifier.fillMaxWidth()) {
            // A wrapped physical line must not be assigned another source number.
            if (firstLine != null && doc.rowCount == doc.lines) Text((firstLine + index).toString(),
                Modifier.padding(end = 10.dp), color = colors.textTertiary, style = style)
            Text(line, style = style, color = color)
        }
    }
    val clipped = doc.rowCount > 18 || doc.chars > 8000
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (clipped) TextButton({ full = true }, Modifier.testTag("step-output-full")) { Text(s.chatOutputViewAll) }
            IconButton(::copy) { Icon(MarkdownIcons.Copy, s.commonCopy) }
        }
        SelectionContainer {
            Column {
                if (!clipped) {
                    for (index in 0 until doc.rowCount) row(index)
                } else {
                    val edge = if (doc.chars > 8000) 1 else 6
                    for (index in 0 until minOf(edge, doc.rowCount)) row(index)
                    val omitted = doc.rowCount - 2 * edge
                    if (omitted > 0) Text(if (doc.rowCount == doc.lines)
                        s.chatOutputHiddenLines(omitted.toLong(), numbers.format(omitted)) else summary,
                        Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.labelSmall, color = colors.textTertiary)
                    for (index in maxOf(edge, doc.rowCount - edge) until doc.rowCount) row(index)
                }
            }
        }
    }
    if (!full) return
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    Dialog(onDismissRequest = { full = false }, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false, securePolicy = SecureFlagPolicy.SecureOn,
    )) {
        Surface(Modifier.fillMaxSize().testTag("step-output-reader"), color = colors.codeWellBg) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ full = false }) { Icon(DshIcons.Close, s.commonClose) }
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(summary, style = MaterialTheme.typography.labelSmall)
                    }
                    val toEnd = list.canScrollForward
                    IconButton({ scope.launch {
                        if (toEnd) {
                            list.scrollToItem(doc.rowCount - 1)
                            list.scrollBy(list.layoutInfo.viewportSize.height.toFloat().coerceAtLeast(
                                (list.layoutInfo.visibleItemsInfo.lastOrNull()?.size ?: 0).toFloat()))
                        } else list.scrollToItem(0)
                    } }, Modifier.testTag("step-output-jump")) {
                        ChatGlyph(if (toEnd) 0xe00e else 0xe014, if (toEnd) s.chatOutputToEnd else s.chatOutputToStart)
                    }
                    IconButton(::copy) { Icon(MarkdownIcons.Copy, s.chatOutputCopyAll) }
                }
                SelectionContainer {
                    LazyColumn(Modifier.fillMaxSize().testTag("step-output-list"), state = list,
                        contentPadding = PaddingValues(16.dp)) {
                        items(doc.rowCount) { index -> row(index) }
                    }
                }
            }
        }
    }
}

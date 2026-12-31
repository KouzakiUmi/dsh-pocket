package io.github.kouzakiumi.dsh_pocket.chat

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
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
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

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

// Android and the JVM's org.json disagree about indentation for single-entry containers.
@OptIn(ExperimentalSerializationApi::class)
private val toolJson = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}

internal fun formatToolArguments(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed == "{}") return ""
    return prettyJsonPayload(trimmed) ?: trimmed
}

internal fun prettyJsonPayload(text: String): String? {
    val trimmed = text.trim()
    if (trimmed.isEmpty() || trimmed.length > 65_536) return null
    if (!(trimmed.startsWith('{') && trimmed.endsWith('}')) &&
        !(trimmed.startsWith('[') && trimmed.endsWith(']'))) return null
    return runCatching {
        toolJson.encodeToString(JsonElement.serializer(), toolJson.parseToJsonElement(trimmed))
    }.getOrNull()
}

@Composable
internal fun ToolSectionCard(
    title: String, copyText: String, s: L10n, error: Boolean = false,
    content: @Composable () -> Unit,
) {
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val colors = DshThemeTokens.colors
    val scheme = MaterialTheme.colorScheme
    val accent = if (error) colors.danger else scheme.onSurfaceVariant
    val background = when {
        surfaces.wallpaperGuarded && !surfaces.wallpaperMoving -> accent.copy(alpha = 0.045f)
        surfaces.hasWallpaper -> colors.codeWellBg.copy(alpha = colors.codeWellBg.alpha * .62f)
        else -> colors.codeWellBg
    }
    val border = when {
        error -> accent.copy(alpha = 0.4f)
        surfaces.wallpaperGuarded -> scheme.onSurface.copy(alpha = 0.12f)
        surfaces.hasWallpaper -> colors.codeWellBorder.copy(alpha = 0.55f)
        else -> colors.codeWellBorder
    }
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    fun copy() {
        val label = try {
            clipboard.setText(AnnotatedString(copyText))
            s.commonCopied
        } catch (_: RuntimeException) { s.commonFailedTryAgain }
        Toast.makeText(context, label, Toast.LENGTH_SHORT).show()
    }
    Surface(
        Modifier.fillMaxWidth(),
        shape = DshShapeTokens.cornerShape(style.codeRadius, style = style.shapes.cornerStyle),
        color = background,
        border = BorderStroke(style.borderWidth, border),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                    color = accent,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(::copy) { Icon(MarkdownIcons.Copy, s.commonCopy + " · " + title) }
            }
            content()
        }
    }
}

/** Callers decide whether this is a real command or a permission's generic detail. */
@Composable
fun ChatToolInput(text: String, s: L10n, command: Boolean) {
    // A changed request must never briefly show the previous command while preparing the new one.
    key(text) {
        TerminalSection(if (command) s.chatCommand else s.chatParameters, text, s, command = command)
    }
}

@Composable
internal fun TerminalSection(
    title: String, text: String, s: L10n,
    command: Boolean = false, ansi: Boolean = false, error: Boolean = false,
) {
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val colors = DshThemeTokens.colors
    val scheme = MaterialTheme.colorScheme
    val accent = when {
        error -> colors.danger
        command -> scheme.primary
        else -> scheme.onSurfaceVariant
    }
    val background = when {
        surfaces.wallpaperGuarded && !surfaces.wallpaperMoving ->
            accent.copy(alpha = if (command) 0.09f else 0.045f)
        surfaces.hasWallpaper -> colors.codeWellBg.copy(alpha = colors.codeWellBg.alpha * .62f)
        else -> colors.codeWellBg
    }
    val border = when {
        command || error -> accent.copy(alpha = 0.4f)
        surfaces.wallpaperGuarded -> scheme.onSurface.copy(alpha = 0.12f)
        surfaces.hasWallpaper -> colors.codeWellBorder.copy(alpha = 0.55f)
        else -> colors.codeWellBorder
    }
    Surface(Modifier.fillMaxWidth(),
        shape = DshShapeTokens.cornerShape(style.codeRadius, style = style.shapes.cornerStyle),
        color = background, border = BorderStroke(style.borderWidth, border)) {
        SessionOutputBlock(title, text, s, ansi = ansi, error = error, compact = true, command = command)
    }
}

@Composable
internal fun SessionOutputBlock(
    title: String, text: String, s: L10n, ansi: Boolean = true, error: Boolean = false,
    firstLine: Int? = null, prose: Boolean = false, compact: Boolean = false, command: Boolean = false,
) {
    val output = if (text.length <= 4096) {
        remember(text, ansi) { SessionOutput.prepare(text, ansi) }
    } else produceState<SessionOutput?>(null, text, ansi) {
        value = withContext(Dispatchers.Default) { SessionOutput.prepare(text, ansi) }
    }.value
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
    var full by remember(title) { mutableStateOf(false) }
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    fun copy() {
        val label = try {
            clipboard.setText(AnnotatedString(output.plain))
            s.commonCopied
        } catch (_: RuntimeException) { s.commonFailedTryAgain }
        Toast.makeText(context, label, Toast.LENGTH_SHORT).show()
    }

    // A single physical line can otherwise push the approval actions several screens away.
    val clipped = if (compact) doc.rowCount > 8 || doc.chars > 240 else doc.rowCount > 18 || doc.chars > 8000
    val row: @Composable (Int, Boolean) -> Unit = { index, preview ->
        val line = remember(doc, index, color, palette) { doc.renderRow(index, color.toArgb(), palette) }
        Row(Modifier.fillMaxWidth()) {
            // A wrapped physical line must not be assigned another source number.
            if (firstLine != null && doc.rowCount == doc.lines) Text((firstLine + index).toString(),
                Modifier.padding(end = 10.dp), color = colors.textTertiary, style = style)
            Text(line, style = style, color = color,
                maxLines = if (preview && clipped && compact) 3 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        }
    }
    val copyLabel = if (command) s.agentCustomCopyCommand else s.commonCopy + " · " + title
    Column(Modifier.fillMaxWidth().padding(horizontal = if (compact) 10.dp else 14.dp, vertical = if (compact) 0.dp else 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                color = when {
                    error -> colors.danger
                    command -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (clipped) TextButton({ full = true }, Modifier.widthIn(max = 112.dp).testTag("step-output-full"),
                contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(s.chatOutputViewAll, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            IconButton(::copy) { Icon(MarkdownIcons.Copy, copyLabel) }
        }
        SelectionContainer {
            Column(Modifier.padding(bottom = if (compact) 10.dp else 0.dp)) {
                if (!clipped) {
                    for (index in 0 until doc.rowCount) row(index, true)
                } else {
                    val edge = if (compact) 2 else if (doc.chars > 8000) 1 else 6
                    for (index in 0 until minOf(edge, doc.rowCount)) row(index, true)
                    val omitted = doc.rowCount - 2 * edge
                    if (omitted > 0) Text(if (doc.rowCount == doc.lines)
                        s.chatOutputHiddenLines(omitted.toLong(), numbers.format(omitted)) else summary,
                        Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.labelSmall, color = colors.textTertiary)
                    for (index in maxOf(edge, doc.rowCount - edge) until doc.rowCount) row(index, true)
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
                    IconButton(::copy) { Icon(MarkdownIcons.Copy, if (compact) copyLabel else s.chatOutputCopyAll) }
                }
                SelectionContainer {
                    LazyColumn(Modifier.fillMaxSize().testTag("step-output-list"), state = list,
                        contentPadding = PaddingValues(16.dp)) {
                        items(doc.rowCount) { index -> row(index, false) }
                    }
                }
            }
        }
    }
}

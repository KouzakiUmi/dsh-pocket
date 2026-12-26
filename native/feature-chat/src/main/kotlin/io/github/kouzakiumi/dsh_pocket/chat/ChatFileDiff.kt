package io.github.kouzakiumi.dsh_pocket.chat

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** A snapshot of the selected tool result. Paths are labels, never read requests. */
@Composable
internal fun ChatFileDiff(change: ChatFileChange, strings: L10n, onClose: () -> Unit) {
    val colors = DshThemeTokens.colors
    val code = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall.copy(
        fontSize = 13.sp, lineHeight = 19.sp,
    ))
    val patch = remember(change) { change.unifiedPatch() }
    var wrap by remember { mutableStateOf(true) }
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

    Dialog(onDismissRequest = onClose, properties = DialogProperties(
        usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn,
    )) {
        Surface(Modifier.fillMaxSize().testTag("chat-file-diff")) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(DshIcons.Close, strings.commonClose) }
                    Text(strings.activityDiffTitle, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { wrap = !wrap }) {
                        Icon(MarkdownIcons.WrapText, if (wrap) strings.activityDiffNoWrap else strings.activityDiffWrap,
                            tint = if (wrap) MaterialTheme.colorScheme.primary else colors.textTertiary)
                    }
                    if (patch != null) IconButton(onClick = { copy(patch, strings.activityDiffCopied) }) {
                        Icon(MarkdownIcons.Copy, strings.activityDiffCopy)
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
                            Text(when {
                                change.created -> strings.activityDiffNewFile
                                change.deleted -> strings.alpha4PatchDeleted
                                else -> strings.activityDiffUnknownLines
                            }, style = MaterialTheme.typography.labelSmall, color = colors.textTertiary)
                        }
                    }
                    TextButton(onClick = { copy(change.path, strings.chatPathCopied) }) {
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
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).background(colors.codeWellBg)) {
                    val rowWidth = Modifier.widthIn(min = maxWidth)
                    val horizontal = rememberScrollState()
                    // Share one horizontal offset across rows and preserve the vertical anchor on wrap.
                    LazyColumn(Modifier.fillMaxSize().then(if (wrap) Modifier else Modifier.horizontalScroll(horizontal))) {
                        change.hunks.forEachIndexed { index, hunk ->
                            if (change.hunks.size > 1) item {
                                Text(strings.activityDiffBlockMarker(index + 1L, change.hunks.size.toLong()),
                                    rowWidth.background(colors.codeWellHeader).padding(horizontal = 12.dp, vertical = 6.dp),
                                    style = code, color = colors.diffHunkFg)
                            }
                            hunk.preview?.let { preview ->
                                item {
                                    Text(preview, rowWidth.padding(12.dp), softWrap = wrap, style = code,
                                        color = colors.codeWellFg, maxLines = 24, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            items(hunk.rows.size) { rowIndex ->
                                val row = hunk.rows[rowIndex]
                                val (background, foreground) = when (row.first()) {
                                    '+' -> colors.diffAddBg to colors.diffAddFg
                                    '-' -> colors.diffDelBg to colors.diffDelFg
                                    else -> colors.codeWellBg to colors.codeWellFg
                                }
                                SelectionContainer {
                                    Text(row, rowWidth.background(background).padding(horizontal = 12.dp, vertical = 1.dp),
                                        softWrap = wrap, color = foreground, style = code)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

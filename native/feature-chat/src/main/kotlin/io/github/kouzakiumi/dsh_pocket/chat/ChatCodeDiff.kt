package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens

internal enum class CodeDiffLine { Hunk, Meta, Add, Delete, Context }

internal fun codeDiffLine(line: String) = when {
    line.startsWith("@@") -> CodeDiffLine.Hunk
    line.startsWith("+++") || line.startsWith("---") || line.startsWith("diff ") || line.startsWith("index ") -> CodeDiffLine.Meta
    line.startsWith('+') -> CodeDiffLine.Add
    line.startsWith('-') -> CodeDiffLine.Delete
    else -> CodeDiffLine.Context
}

/** A single selectable text runs across wrapped hunks. The gutter colour extends to both edges. */
@Composable
internal fun ChatCodeDiff(code: String, wrap: Boolean, style: TextStyle) {
    val colors = DshThemeTokens.colors
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val paper = LocalChatPreferences.current.wallpaper || DshThemeTokens.surfaces.hasWallpaper
    val rows = remember(code) {
        var start = 0
        code.trimEnd('\n').lineSequence().map { line ->
            val at = start
            start += line.length + 1
            Triple(at, at + line.length, codeDiffLine(line))
        }.toList()
    }
    val text = remember(code, colors, muted) {
        buildAnnotatedString {
            append(code.trimEnd('\n'))
            rows.forEach { (from, to, kind) ->
                val ink = when (kind) {
                    CodeDiffLine.Hunk -> colors.diffHunkFg
                    CodeDiffLine.Add -> colors.diffAddFg
                    CodeDiffLine.Delete -> colors.diffDelFg
                    CodeDiffLine.Meta -> muted
                    CodeDiffLine.Context -> return@forEach
                }
                addStyle(SpanStyle(color = ink), from, to)
            }
        }
    }
    var layout by remember(text, wrap) { mutableStateOf<TextLayoutResult?>(null) }
    val pan = if (wrap) Modifier else Modifier.preferHorizontalChild().horizontalScroll(rememberScrollState())
    Text(text, style = style, softWrap = wrap, onTextLayout = { layout = it },
        modifier = Modifier.fillMaxWidth().then(pan).padding(vertical = 12.dp).testTag("markdown_code_diff")
            .drawBehind {
                val measured = layout ?: return@drawBehind
                rows.forEach { (from, to, kind) ->
                    val background = when (kind) {
                        CodeDiffLine.Hunk -> colors.codeWellHeader
                        CodeDiffLine.Add -> colors.diffAddBg
                        CodeDiffLine.Delete -> colors.diffDelBg
                        else -> return@forEach
                    }
                    val top = measured.getLineTop(measured.getLineForOffset(from))
                    val bottom = measured.getLineBottom(measured.getLineForOffset(to - 1))
                    val color = if (paper) background.copy(alpha = if (kind == CodeDiffLine.Hunk) .72f else .78f) else background
                    drawRect(color, Offset(0f, top), Size(size.width, bottom - top))
                }
            }.padding(horizontal = 16.dp))
}

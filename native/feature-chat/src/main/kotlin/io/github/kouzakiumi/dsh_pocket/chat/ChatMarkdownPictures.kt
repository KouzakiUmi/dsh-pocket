package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import kotlinx.coroutines.CancellationException

fun interface ChatWorkspacePictures {
    /** Resolve a path only. The source revalidates the original reply before and after reading. */
    fun resolve(reply: AssistantChatItem, url: String): ChatPictureSource?
    fun toolImage(item: ToolChatItem, turn: Int?): ChatPictureSource? = null
}

val LocalChatWorkspacePictures = compositionLocalOf<ChatWorkspacePictures?> { null }

internal val LocalMarkdownPictures = compositionLocalOf<Map<String, ChatPictureSource>> { emptyMap() }

internal class MarkdownPictures(
    val blocks: List<MarkdownBlock>,
    val files: Map<String, ChatPictureSource>,
)

/** The ordinary parser never treats a path as an image loader. Only an owning assistant message
 * can nominate files here. Do not inspect source fragments inside code blocks or links. */
internal fun markdownWorkspacePictures(
    blocks: List<MarkdownBlock>,
    resolve: ((String) -> ChatPictureSource?)?,
): MarkdownPictures {
    if (resolve == null) return MarkdownPictures(blocks, emptyMap())
    val files = linkedMapOf<String, ChatPictureSource>()
    fun file(url: String): Boolean {
        if (url.length !in 1..4096 || url.startsWith("data:", true) || url.startsWith("http:", true) ||
            url.startsWith("https:", true) || url.startsWith("//")) return false
        if (url in files) return true
        files[url] = resolve(url) ?: return false
        return true
    }
    fun collect(input: List<MarkdownBlock>): List<MarkdownBlock> = buildList {
        for (block in input) when (block) {
            is MarkdownBlock.Image -> {
                if (!block.safe) file(block.url)
                add(block)
            }
            is MarkdownBlock.Paragraph -> {
                var first = 0
                for ((i, part) in block.inlines.withIndex()) {
                    if (part !is MarkdownInline.InlineImage || !file(part.url)) continue
                    if (first < i) add(MarkdownBlock.Paragraph(block.inlines.subList(first, i)))
                    add(MarkdownBlock.Image(part.alt, part.url, safe = false))
                    first = i + 1
                }
                if (first == 0) add(block)
                else if (first < block.inlines.size) add(MarkdownBlock.Paragraph(block.inlines.drop(first)))
            }
            is MarkdownBlock.BlockQuote -> add(block.copy(blocks = collect(block.blocks)))
            is MarkdownBlock.Alert -> add(block.copy(blocks = collect(block.blocks)))
            is MarkdownBlock.ListBlock -> add(block.copy(items = block.items.map { it.copy(blocks = collect(it.blocks)) }))
            else -> add(block)
        }
    }
    return MarkdownPictures(collect(blocks), files)
}

/** The tap target and height are independent of a background decode, retry and failure. */
internal fun Modifier.markdownPictureFrame(maxHeight: androidx.compose.ui.unit.Dp) =
    fillMaxWidth().heightIn(min = 64.dp, max = maxHeight).layout { measurable, constraints ->
        val height = (if (constraints.hasBoundedWidth) constraints.maxWidth * 3 / 4 else constraints.maxHeight)
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        val child = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
        layout(child.width, height) { child.placeRelative(0, 0) }
    }

@Composable
internal fun MarkdownWorkspaceImage(
    source: ChatPictureSource, alt: String, strings: L10n?, open: () -> Unit, hold: (() -> Unit)?,
) = key(source) {
    var attempt by remember { mutableIntStateOf(0) }
    val result by produceState<Result<ImageBitmap>?>(null, attempt) {
        value = null
        value = try {
            Result.success(loadPicture(source, 1200).bitmap)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    val image = result?.getOrNull()
    val description = alt.ifBlank { source.name }
    Box(Modifier.markdownPictureFrame(480.dp), contentAlignment = Alignment.Center) {
        when {
            image != null -> Image(image, description,
                Modifier.matchParentSize().clip(DshThemeTokens.style.cardShape()).testTag("markdown_workspace_image")
                    .combinedClickable(onClick = open, onLongClick = hold), contentScale = ContentScale.Fit)
            result == null -> CircularProgressIndicator(Modifier.size(22.dp))
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(strings?.viewArtifactImageFailed ?: description)
                if (strings != null) TextButton(onClick = { attempt++ },
                    modifier = Modifier.testTag("markdown_workspace_retry")) { Text(strings.commonRetry) }
            }
        }
    }
}

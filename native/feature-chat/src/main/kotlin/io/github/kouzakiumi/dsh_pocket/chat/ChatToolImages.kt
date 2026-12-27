package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImagePart
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import kotlinx.coroutines.CancellationException

@Composable
internal fun ToolWorkspaceImage(item: ToolChatItem, labels: ChatTimelineLabels) {
    val files = LocalChatWorkspacePictures.current ?: return
    val gallery = LocalChatPictures.current ?: return
    val turn = LocalChatTurnLayout.current?.turns?.owner(item)?.turn
    val image = remember(item, files, turn) { files.toolImage(item, turn) } ?: return
    val canHold = labels.visualStrings != null && LocalVisualImageActions.current != null
    Box(Modifier.heightIn(max = 280.dp)) {
        MarkdownWorkspaceImage(image, image.name, labels.visualStrings,
            open = { gallery(ChatPictureSelection(listOf(image), 0)) },
            hold = if (canHold) ({ gallery(ChatPictureSelection(listOf(image), 0, true)) }) else null)
    }
}

private class ToolPicture(val attachment: ImageAttachment?, val source: ChatPictureSource)

/** The original collapsed group decodes three tiles only. A tap opens the full deduplicated
 * gallery at that tile. Reads remain bound to the authenticated image owner, even after scrolling. */
@Composable
internal fun ToolImageStrip(
    row: TimelineDisclosure, labels: ChatTimelineLabels,
    load: (suspend (ImageAttachment) -> ByteArray)?, onClick: ((ImageAttachment) -> Unit)?,
) {
    val files = LocalChatWorkspacePictures.current
    val turns = LocalChatTurnLayout.current?.turns
    val gallery = LocalChatPictures.current
    val calls = when (row) {
        is TimelineDisclosure.Tools -> row.calls
        is TimelineDisclosure.Process -> row.calls
    }
    val pictures = remember(calls, files, turns, load, labels.image) {
        val seen = hashSetOf<String>()
        buildList<ToolPicture> {
            for (item in calls) {
                if (item.status != ToolStatus.SUCCEEDED) continue
                if (load != null) for (part in item.resultParts) {
                    val image = (part as? ImagePart)?.attachment ?: continue
                    if (image.attachmentId.isBlank() || !seen.add("id:" + image.attachmentId)) continue
                    add(ToolPicture(image, ChatPictureSource(image.name ?: labels.image) { load(image) }))
                }
                if (files != null) {
                    val path = item.readImagePath() ?: continue
                    if (!seen.add("file:" + path)) continue
                    val image = files.toolImage(item, turns?.owner(item)?.turn) ?: continue
                    add(ToolPicture(null, image))
                }
            }
        }
    }
    if (pictures.isEmpty()) return
    val side = with(LocalDensity.current) { 22.dp.roundToPx() }
    Row(Modifier.testTag("chat-tool-images"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        pictures.take(3).forEachIndexed { index, picture ->
            key(picture) {
                val image by produceState<ImageBitmap?>(null, side) {
                    value = try {
                        loadPicture(picture.source, side).bitmap
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) { null }
                }
                Box(Modifier.size(22.dp).clip(RoundedCornerShape(5.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .testTag("chat-tool-image-" + index).clickable(onClickLabel = picture.source.name) {
                        if (onClick != null && picture.attachment != null) onClick(picture.attachment)
                        else gallery?.invoke(ChatPictureSelection(pictures.map { it.source }, index))
                    }, contentAlignment = Alignment.Center) {
                    val preview = image
                    if (preview != null) Image(preview, picture.source.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else ChatGlyph(0xe01d, labels.image, 15)
                }
            }
        }
        if (pictures.size > 3) Text("+" + (pictures.size - 3), style = MaterialTheme.typography.labelSmall)
    }
}

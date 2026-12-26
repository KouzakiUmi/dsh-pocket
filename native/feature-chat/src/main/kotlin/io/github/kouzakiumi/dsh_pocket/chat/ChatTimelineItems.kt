package io.github.kouzakiumi.dsh_pocket.chat

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.FileAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.FilePart
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImagePart
import io.github.kouzakiumi.dsh_pocket.nativeclient.NoticeChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem

@Composable
internal fun ChatTimelineItem(
    item: ChatItem,
    itemKey: String,
    labels: ChatTimelineLabels,
    onFork: ((AssistantChatItem) -> Unit)?,
    onEdit: ((UserChatItem) -> Unit)?,
    onQuote: ((String) -> Unit)?,
    onLink: (String) -> Unit,
    onImage: (String) -> Unit,
    onTool: ((ToolChatItem) -> Unit)?,
    onNotice: ((NoticeChatItem) -> Unit)?,
    onFileChange: ((ChatFileChange) -> Unit)?,
    workspaceCwd: String?,
    onWorkspaceFile: ((String) -> Unit)?,
    onImageAttachment: ((ImageAttachment) -> Unit)?,
    onFileAttachment: ((FileAttachment) -> Unit)?,
    loadImage: (suspend (ImageAttachment) -> ByteArray)?,
    replyActions: (@Composable (AssistantChatItem) -> Unit)? = null,
    onVisualDraft: ((String) -> Unit)? = null,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .testTag("$TIMELINE_ITEM_TAG-$itemKey"),
    ) {
        when (item) {
            is UserChatItem -> UserMessage(
                item = item,
                itemKey = itemKey,
                labels = labels,
                onEdit = onEdit,
                onQuote = onQuote,
                onImageAttachment = onImageAttachment,
                onFileAttachment = onFileAttachment,
                loadImage = loadImage,
            )
            is AssistantChatItem -> AssistantMessage(
                item = item,
                itemKey = itemKey,
                labels = labels,
                onFork = onFork,
                replyActions = replyActions,
                onVisualDraft = onVisualDraft,
                onQuote = onQuote,
                onLink = onLink,
                onImage = onImage,
                onImageAttachment = onImageAttachment,
                loadImage = loadImage,
            )
            is ToolChatItem -> ToolMessage(
                item = item,
                itemKey = itemKey,
                labels = labels,
                onTool = onTool,
                onLink = onLink,
                onImage = onImage,
                onFileChange = onFileChange,
                workspaceCwd = workspaceCwd,
                onWorkspaceFile = onWorkspaceFile,
                onImageAttachment = onImageAttachment,
                onFileAttachment = onFileAttachment,
                loadImage = loadImage,
            )
            is NoticeChatItem -> NoticeMessage(item, itemKey, labels, onNotice)
        }
    }
}

@Composable
private fun UserMessage(
    item: UserChatItem,
    itemKey: String,
    labels: ChatTimelineLabels,
    onEdit: ((UserChatItem) -> Unit)?,
    onQuote: ((String) -> Unit)?,
    onImageAttachment: ((ImageAttachment) -> Unit)?,
    onFileAttachment: ((FileAttachment) -> Unit)?,
    loadImage: (suspend (ImageAttachment) -> ByteArray)?,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = DshThemeTokens.style.bubbleShape(),
        color = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
        border = DshThemeTokens.style.userBubbleBorder?.let { androidx.compose.foundation.BorderStroke(1.dp, it) },
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (item.text.isNotEmpty()) {
                BoundedMessage(item.text, labels) {
                    SelectionContainer {
                        Text(
                            text = item.text,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
            ImageAttachments(item.images, labels.image, loadImage, onImageAttachment)
            item.files.forEach { file ->
                FileAttachmentTile(
                    file = file,
                    label = labels.file,
                    onClick = onFileAttachment?.let { callback -> { callback(file) } },
                )
            }
            if (onEdit != null || onQuote != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (onEdit != null) {
                        TextButton(
                            modifier = Modifier.testTag("$TIMELINE_ITEM_TAG-$itemKey-edit"),
                            onClick = { onEdit(item) },
                        ) { Text(labels.edit) }
                    }
                    if (onQuote != null) {
                        TextButton(
                            modifier = Modifier.testTag("$TIMELINE_ITEM_TAG-$itemKey-quote"),
                            onClick = { onQuote(item.text) },
                        ) { Text(labels.quote) }
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AssistantMessage(
    item: AssistantChatItem,
    itemKey: String,
    labels: ChatTimelineLabels,
    replyActions: (@Composable (AssistantChatItem) -> Unit)?,
    onVisualDraft: ((String) -> Unit)?,
    onFork: ((AssistantChatItem) -> Unit)?,
    onQuote: ((String) -> Unit)?,
    onLink: (String) -> Unit,
    onImage: (String) -> Unit,
    onImageAttachment: ((ImageAttachment) -> Unit)?,
    loadImage: (suspend (ImageAttachment) -> ByteArray)?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (item.reasoning.isNotBlank()) {
            ProcessCard(
                key = "$itemKey-reasoning",
                label = labels.thinking,
                content = item.reasoning,
                streaming = item.streaming,
                labels = labels,
                onLink = onLink,
                onImage = onImage,
            )
        } else if (item.text.isBlank() && item.streaming) {
            ProcessCard(
                key = "$itemKey-thinking",
                label = labels.thinking,
                content = "",
                streaming = true,
                labels = labels,
                onLink = onLink,
                onImage = onImage,
            )
        }
        if (item.text.isNotBlank() || item.images.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = DshThemeTokens.style.cardShape(),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = DshThemeTokens.style.assistantBorder?.let { androidx.compose.foundation.BorderStroke(1.dp, it) },
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (item.text.isNotBlank()) BoundedMessage(item.text, labels) {
                        ChatMarkdown(
                            labels = labels.markdown,
                            text = item.text,
                            modifier = Modifier.fillMaxWidth(),
                            onLink = onLink,
                            onImage = onImage,
                            useReadingFont = true,
                            visualStrings = if (item.settledReply && LocalChatPreferences.current.visualReplies)
                                labels.visualStrings else null,
                            onVisualDraft = onVisualDraft,
                        )
                    }
                    ImageAttachments(item.images, labels.image, loadImage, onImageAttachment)
                    if (onFork != null && item.seq != null || onQuote != null || replyActions != null) {
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (onFork != null && item.seq != null) {
                                TextButton(
                                    modifier = Modifier.testTag("$TIMELINE_ITEM_TAG-$itemKey-fork"),
                                    onClick = { onFork(item) },
                                ) { Text(labels.fork) }
                            }
                            if (onQuote != null) {
                                TextButton(
                                    modifier = Modifier.testTag("$TIMELINE_ITEM_TAG-$itemKey-quote"),
                                    onClick = { onQuote(item.text) },
                                ) { Text(labels.quote) }
                            }
                            if (!item.streaming) replyActions?.invoke(item)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProcessCard(
    key: String,
    label: String,
    content: String,
    streaming: Boolean,
    labels: ChatTimelineLabels,
    onLink: (String) -> Unit,
    onImage: (String) -> Unit,
) {
    var expanded by rememberSaveable(key = key) { mutableStateOf(streaming) }
    val colors = DshThemeTokens.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = DshThemeTokens.style.cardShape(),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                if (streaming) {
                    Text(
                        text = labels.streaming,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.info,
                    )
                } else {
                    Text(
                        text = if (expanded) labels.collapse else labels.expand,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.info,
                    )
                }
            }
            if (content.isNotBlank() && (expanded || streaming)) {
                BoundedMessage(content, labels) {
                    ChatMarkdown(
                        labels = labels.markdown,
                        text = content,
                        modifier = Modifier.fillMaxWidth(),
                        onLink = onLink,
                        onImage = onImage,
                        secondary = true,
                        useReadingFont = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolMessage(
    item: ToolChatItem,
    itemKey: String,
    labels: ChatTimelineLabels,
    onTool: ((ToolChatItem) -> Unit)?,
    onLink: (String) -> Unit,
    onImage: (String) -> Unit,
    onFileChange: ((ChatFileChange) -> Unit)?,
    workspaceCwd: String?,
    onWorkspaceFile: ((String) -> Unit)?,
    onImageAttachment: ((ImageAttachment) -> Unit)?,
    onFileAttachment: ((FileAttachment) -> Unit)?,
    loadImage: (suspend (ImageAttachment) -> ByteArray)?,
) {
    val summary = remember(item.callId, item.name, item.arguments) { chatToolSummary(item) }
    val changes = remember(item.callId, item.name, item.arguments, item.status, item.meta) { chatFileChanges(item) }
    var expanded by rememberSaveable(key = itemKey) { mutableStateOf(false) }
    val media = remember(item, workspaceCwd) { chatMediaResult(item, workspaceCwd) }
    val status = media?.status ?: item.status
    val statusColor = when (status) {
        ToolStatus.FAILED, ToolStatus.DENIED -> DshThemeTokens.colors.danger
        ToolStatus.SUCCEEDED -> DshThemeTokens.colors.success
        ToolStatus.AWAITING_APPROVAL -> DshThemeTokens.colors.warning
        else -> DshThemeTokens.colors.info
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = DshThemeTokens.style.cardShape(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = androidx.compose.foundation.BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        expanded = !expanded
                        onTool?.invoke(item)
                    }
                    .testTag("$TIMELINE_ITEM_TAG-$itemKey-tool"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = summary.title.ifBlank { labels.tool },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val detail = if (media != null && labels.visualStrings != null) {
                        media.description(labels.visualStrings)
                    } else summary.detail
                    detail?.let {
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = labels.toolStatus[status] ?: labels.tool,
                    style = MaterialTheme.typography.labelMedium,
                    color = statusColor,
                )
                Text(
                    text = if (expanded) labels.collapse else labels.expand,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            media?.files?.forEach { path ->
                TextButton(onClick = { onWorkspaceFile?.invoke(path) }, enabled = onWorkspaceFile != null) {
                    Text(path, Modifier.fillMaxWidth(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (changes.isNotEmpty()) {
                FileChangeCard(itemKey = itemKey, changes = changes, labels = labels, onFileChange = onFileChange)
            }
            if (expanded) {
                if (item.arguments.isNotBlank()) {
                    BoundedMessage(item.arguments, labels) {
                        Text(
                            text = item.arguments,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                ImageAttachments(
                    item.resultParts.mapNotNull { (it as? ImagePart)?.attachment },
                    labels.image, loadImage, onImageAttachment,
                )
                item.resultParts.filterIsInstance<FilePart>().forEach { part ->
                    FileAttachmentTile(
                        file = part.attachment,
                        label = labels.file,
                        onClick = onFileAttachment?.let { callback -> { callback(part.attachment) } },
                    )
                }
                if (item.resultText.isNotBlank()) {
                    BoundedMessage(item.resultText, labels) {
                        ChatMarkdown(
                            labels = labels.markdown,
                            text = item.resultText,
                            modifier = Modifier.fillMaxWidth(),
                            onLink = onLink,
                            onImage = onImage,
                            useReadingFont = true,
                        )
                    }
                }
                item.failure?.let { failure ->
                    Text(
                        text = listOf(failure.name, failure.code, failure.reason)
                            .filterNot { it.isNullOrBlank() }
                            .joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = DshThemeTokens.colors.danger,
                    )
                }
            }
        }
    }
}

private fun ChatMediaResult.description(strings: L10n): String = with(strings) {
    val kind = if (video) mediaKindVideo else mediaKindImage
    val state = when (status) {
        ToolStatus.RUNNING -> mediaGenerating
        ToolStatus.SUCCEEDED -> mediaAiGenerated
        else -> when (error) {
            "cancelled" -> mediaCancelled
            "policy", "policy-input" -> mediaErrorPolicyInput
            "policy-output" -> mediaErrorPolicyOutput
            "auth", "unauthorized" -> mediaErrorAuth
            "balance", "insufficient-balance" -> mediaErrorBalance
            "quota", "daily-limit" -> mediaErrorQuota
            "unavailable", "network", "timeout", "server" -> mediaErrorUnavailable
            "expired" -> mediaErrorExpired
            else -> mediaErrorGeneric
        }
    }
    "$kind · $state"
}

@Composable
private fun NoticeMessage(
    item: NoticeChatItem,
    itemKey: String,
    labels: ChatTimelineLabels,
    onNotice: ((NoticeChatItem) -> Unit)?,
) {
    val isError = item.kind == "error"
    val colors = DshThemeTokens.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = onNotice != null) { onNotice?.invoke(item) }
            .testTag("$TIMELINE_ITEM_TAG-$itemKey-notice"),
        shape = DshThemeTokens.style.cardShape(),
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (isError) {
                Icon(
                    imageVector = DshIcons.Warning,
                    contentDescription = labels.notice,
                    tint = colors.danger,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BoundedMessage(item.text, labels) {
                    Text(text = item.text, style = MaterialTheme.typography.bodyMedium)
                }
                item.details?.takeIf { it.isNotBlank() }?.let { details ->
                    BoundedMessage(details, labels) {
                        Text(
                            text = details,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FileChangeCard(
    itemKey: String,
    changes: List<ChatFileChange>,
    labels: ChatTimelineLabels,
    onFileChange: ((ChatFileChange) -> Unit)?,
) {
    val colors = DshThemeTokens.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = labels.changedFiles, style = MaterialTheme.typography.labelLarge)
            changes.forEachIndexed { index, change ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = onFileChange != null) { onFileChange?.invoke(change) }
                        .testTag("$TIMELINE_ITEM_TAG-$itemKey-file-$index-${change.path.hashCode()}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = DshIcons.ChevronRight,
                        contentDescription = labels.attachment,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = change.path,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = when {
                                change.created -> labels.created
                                change.deleted -> labels.deleted
                                else -> labels.modified
                            },
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    if (change.added != null || change.removed != null) {
                        Text(
                            text = listOfNotNull(
                                change.added?.let { "+$it" },
                                change.removed?.let { "-$it" },
                            ).joinToString(" "),
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = if ((change.removed ?: 0) > 0) colors.warning else colors.success,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ImageAttachments(
    images: List<ImageAttachment>,
    label: String,
    loadImage: (suspend (ImageAttachment) -> ByteArray)?,
    onClick: ((ImageAttachment) -> Unit)?,
) {
    if (images.isEmpty()) return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(images.size) { index ->
            val image = images[index]
            ImageAttachmentTile(image, label, loadImage, onClick?.let { callback -> { callback(image) } })
        }
    }
}

@Composable
private fun ImageAttachmentTile(
    image: ImageAttachment,
    label: String,
    loadImage: (suspend (ImageAttachment) -> ByteArray)?,
    onClick: (() -> Unit)?,
): Unit = key(loadImage, image.attachmentId) {
    var preview by remember { mutableStateOf(false) }
    val thumbnail = attachmentBitmap(image, loadImage, 320)
    val open: (() -> Unit)? = onClick ?: if (thumbnail != null) ({ preview = true }) else null
    val modifier = Modifier
        .size(96.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .then(if (open != null) Modifier.clickable(onClick = open) else Modifier)
    if (thumbnail != null) {
        Image(thumbnail.asImageBitmap(), label, modifier, contentScale = ContentScale.Crop)
        if (preview) Dialog(onDismissRequest = { preview = false }) {
            val large = attachmentBitmap(image, loadImage, 1600)
            Image(
                (large ?: thumbnail).asImageBitmap(), image.name ?: label,
                Modifier.fillMaxWidth().clickable { preview = false },
                contentScale = ContentScale.Fit,
            )
        }
    } else {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(text = label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun attachmentBitmap(
    image: ImageAttachment,
    load: (suspend (ImageAttachment) -> ByteArray)?,
    side: Int,
): Bitmap? {
    if (load == null) return null
    return produceState<Bitmap?>(null, load, image.attachmentId, side) {
        value = try {
            withContext(Dispatchers.IO) { decodeUpright(load(image), side) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }.value
}

@Composable
private fun FileAttachmentTile(
    file: FileAttachment,
    label: String,
    onClick: (() -> Unit)?,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Row(
            Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = label, style = MaterialTheme.typography.labelMedium)
            Text(
                text = file.name ?: file.attachmentId.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            file.bytes?.let { bytes ->
                Text(text = bytes.toString(), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

package io.github.kouzakiumi.dsh_pocket.chat

import android.graphics.Bitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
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
    peerQuestions: Map<String, String>,
    itemKey: String,
    timeline: ChatTimelineState,
    showActions: Boolean,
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
    footnote: ChatTurnFootnote? = null,
    hideReasoning: Boolean = false,
    groupedEdit: Boolean = false,
    pluginCard: ChatPluginToolCard? = null,
    brokenCard: Boolean = false,
    cardOutside: Boolean = false,
    slice: ReplySlice? = null,
    replyMenu: ChatReplyMenu? = null,
) {
    Column(
        Modifier
            .widthIn(max = DshSpace.readingWidth)
            .fillMaxWidth()
            .testTag("$TIMELINE_ITEM_TAG-$itemKey"),
    ) {
        when (item) {
            is UserChatItem -> UserMessage(
                item = item,
                peerQuestions = peerQuestions,
                readSelection = replyMenu?.onReadSelection,
                onLink = onLink,
                onImage = onImage,
                timeline = timeline,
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
                slice = slice,
                hideReasoning = hideReasoning,
                timeline = timeline,
                showActions = showActions,
                itemKey = itemKey,
                labels = labels,
                onFork = onFork,
                replyActions = replyActions,
                replyMenu = replyMenu,
                footnote = footnote,
                onVisualDraft = onVisualDraft,
                onQuote = onQuote,
                onLink = onLink,
                onImage = onImage,
                onImageAttachment = onImageAttachment,
                loadImage = loadImage,
            )
            is ToolChatItem -> ToolMessage(
                item = item,
                groupedEdit = groupedEdit,
                pluginCard = pluginCard,
                brokenCard = brokenCard,
                cardOutside = cardOutside,
                timeline = timeline,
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
            is NoticeChatItem -> {
                val command = item.command
                val strings = labels.visualStrings
                if (command != null && strings != null) ChatCommandRow(command, strings)
                else NoticeMessage(item, itemKey, labels, onNotice)
            }
        }
        if (!showActions && footnote != null) labels.visualStrings?.let { TurnLabel(footnote, it) }
    }
}

@Composable
private fun UserMessage(
    item: UserChatItem,
    peerQuestions: Map<String, String>,
    readSelection: ((String) -> Unit)?,
    onLink: (String) -> Unit,
    onImage: (String) -> Unit,
    timeline: ChatTimelineState,
    itemKey: String,
    labels: ChatTimelineLabels,
    onEdit: ((UserChatItem) -> Unit)?,
    onQuote: ((String) -> Unit)?,
    onImageAttachment: ((ImageAttachment) -> Unit)?,
    onFileAttachment: ((FileAttachment) -> Unit)?,
    loadImage: (suspend (ImageAttachment) -> ByteArray)?,
) {
    val delivery = remember(item) { parsePeerDelivery(item.requestId, item.text) }
    if (delivery != null) {
        val strings = labels.visualStrings ?: labels.markdown.strings ?: L10n.forTag("en")
        PeerDeliveryCard(delivery, peerQuestions, labels, strings, onLink, onImage) {
            if (item.images.isNotEmpty() || item.files.isNotEmpty()) {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ImageAttachments(item.images, labels, loadImage, onImageAttachment)
                    item.files.forEach { file ->
                        FileAttachmentTile(file, labels.file, onFileAttachment?.let { callback -> { callback(file) } })
                    }
                }
            }
        }
        return
    }
    val style = DshThemeTokens.style
    val visible = remember(item.text) { withoutAppNotes(item.text) }
    val generation = remember(visible) { GenerateHeader.parse(visible) }
    val presentation = generation?.second ?: labels.visualStrings?.let { visualReplyChip(visible, it) } ?: visible
    val body = remember(presentation) { chatBubbleText(presentation) }
    var menu by remember(visible, if (labels.editAsDraft) item else null) { mutableStateOf(false) }
    val edit = onEdit?.takeIf {
        item.sourceKind == "user" && (!labels.editAsDraft || item.canRestoreText && presentation == item.text)
    }?.let { edit -> { edit(item) } }
    val tag = "$TIMELINE_ITEM_TAG-$itemKey"
    if (menu) MessageMenu(
        itemKey, generation?.second ?: visible, labels, onQuote, wholeQuote = body.body,
        onEdit = edit, messageId = item.messageId, onClose = { menu = false },
    )
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        ThemeRoleTag(user = true, languageTag = labels.visualStrings?.locale?.tag)
        Column(
            Modifier.fillMaxWidth(style.shapes.bubbleMaxWidth.toFloat()),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ImageAttachments(item.images, labels, loadImage, onImageAttachment, alignEnd = true)
            item.files.forEach { file ->
                FileAttachmentTile(file, labels.file, onFileAttachment?.let { callback -> { callback(file) } })
            }
            if (visible.isNotBlank() || (item.files.isEmpty() && item.images.isEmpty())) {
                UserBubbleSurface(
                    Modifier.testTag("$tag-bubble").messageGestures(
                        labels, onTap = { timeline.toggleStamp(itemKey) }, onMenu = { menu = true }, onEdit = edit,
                    ),
                ) {
                    BoundedMessage(presentation, labels, maskPreview = true) {
                        body.quote?.let { quote ->
                            val line = remember(quote) { chatQuotePreview(quote) }
                            val ink = LocalContentColor.current
                            Text(
                                line,
                                Modifier.testTag("$tag-passage").messageRule(ink.copy(alpha = 0.35f), 2.dp)
                                    .padding(start = 8.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = ink.copy(alpha = 0.85f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (body.body.isNotEmpty()) {
                            val masked = remember(body.body) { chatMaskedText(body.body) }
                            var shown by remember(body.body) { mutableStateOf(false) }
                            MessageSelection(passageActions(body.body, item.messageId, labels, onQuote, readSelection)) {
                                Text(
                                    chatMentionDisplay(if (shown) body.body else masked),
                                    Modifier.padding(top = if (body.quote == null) 0.dp else 6.dp),
                                    style = style.readingTextStyle(MaterialTheme.typography.bodyLarge),
                                )
                            }
                            if (masked != body.body) IconButton(onClick = { shown = !shown },
                                modifier = Modifier.size(32.dp).testTag("$tag-visibility")) {
                                Icon(if (shown) DshIcons.VisibilityOff else DshIcons.Visibility,
                                    if (shown) labels.visualStrings?.activitySecretHide ?: labels.collapse
                                    else labels.visualStrings?.activitySecretShow ?: labels.expand,
                                    Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
        generation?.first?.let { header ->
            labels.visualStrings?.let { strings ->
                val muted = DshThemeTokens.colors.textTertiary
                Row(Modifier.padding(top = 4.dp, end = 8.dp).testTag("$tag-generation"),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    ChatGlyph(if (header.video) 0xe094 else 0xe01d, size = 12, color = muted)
                    Text(header.summary(strings), style = MaterialTheme.typography.labelSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = muted)
                }
            }
        }
        if (timeline.stamp == itemKey && item.time > 0) MessageStamp(item.time)
        VersionNavigation(LocalChatReplyActions.current?.byPrompt?.get(item.seq), labels.visualStrings, tag)
    }
}

@Composable
private fun AssistantMessage(
    item: AssistantChatItem,
    slice: ReplySlice?,
    hideReasoning: Boolean,
    timeline: ChatTimelineState,
    showActions: Boolean,
    itemKey: String,
    labels: ChatTimelineLabels,
    replyActions: (@Composable (AssistantChatItem) -> Unit)?,
    replyMenu: ChatReplyMenu?,
    footnote: ChatTurnFootnote?,
    onVisualDraft: ((String) -> Unit)?,
    onFork: ((AssistantChatItem) -> Unit)?,
    onQuote: ((String) -> Unit)?,
    onLink: (String) -> Unit,
    onImage: (String) -> Unit,
    onImageAttachment: ((ImageAttachment) -> Unit)?,
    loadImage: (suspend (ImageAttachment) -> ByteArray)?,
) {
    var menu by remember(item.text, item.streaming) { mutableStateOf(false) }
    val actions = LocalChatReplyActions.current
    val fork = onFork?.takeIf { showActions && item.canBranch(actions?.branchable) }?.let { fork -> { fork(item) } }
    val regenerate = actions?.takeIf { showActions && it.regenerateSeq != null && it.regenerateSeq == item.seq }
    val hasText = item.text.isNotBlank()
    val answerKey = slice?.owner ?: itemKey
    if (menu && hasText && !item.streaming) {
        val review = LocalChatSecondLook.current?.takeIf {
            item.settledReply && (it.canReview?.invoke(item) ?: (regenerate != null && !regenerate.regenerating))
        }
        val plain = remember(item.text, labels.visualStrings) {
            labels.visualStrings?.let { chatReplyPlainText(item.text, it) } ?: item.text
        }
        MessageMenu(answerKey, plain, labels, onQuote, onFork = fork, messageId = item.messageId,
            pluginText = item.text, reading = replyMenu?.reading == item.id,
            onShare = replyMenu?.takeIf { item.settledReply }?.let { actions -> { actions.onShare(item) } },
            onRead = replyMenu?.let { actions -> { actions.onRead(item, plain) } },
            onSecondLook = review?.let { candidate -> { candidate.onSecondLook(item) } },
            regenerate = regenerate, onClose = { menu = false })
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!hideReasoning && item.reasoning.isNotBlank() && !LocalHostUiConfig.current.hides("reasoningDetails")) {
            ProcessCard(itemKey, item.reasoning, !hasText && item.streaming, labels,
                onLink, onImage)
        } else if (!hasText && item.streaming) {
            ChatTypingIndicator(labels.visualStrings?.chatReplying ?: labels.streaming)
        }
        if (hasText) {
            val style = DshThemeTokens.style
            val useReplyReadingFont = style.pack == null || style.components.useReadingFontForReply
            val modifier = Modifier.testTag("$TIMELINE_ITEM_TAG-$itemKey-reply")
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
                if (slice == null || slice.start == 0) {
                    ThemeRoleTag(user = false, languageTag = labels.visualStrings?.locale?.tag)
                }
                AssistantSurface(
                    if (item.streaming) modifier else modifier.messageGestures(
                        labels, onTap = { timeline.toggleStamp(answerKey) }, onMenu = { menu = true },
                    ),
                ) {
                    Column {
                        val part = if (slice == null) item.text else remember(item.text, slice) {
                            item.text.substring(slice.start, slice.end ?: item.text.length)
                        }
                        if (slice != null && !slice.markdown) {
                            val passages = passageActions(item.text, item.messageId, labels, onQuote, replyMenu?.onReadSelection)
                            androidx.compose.runtime.CompositionLocalProvider(LocalPassageActions provides passages) {
                                MessageSelection {
                                    Text(
                                        part,
                                        style = if (useReplyReadingFont) style.readingTextStyle(MaterialTheme.typography.bodyLarge)
                                        else MaterialTheme.typography.bodyLarge,
                                        modifier = Modifier.fillMaxWidth().testTag("chat-reply-part-" + slice.start),
                                    )
                                }
                            }
                            if (slice.end == null && slice.fullReader) LongMessageReader(item.text, labels)
                        } else BoundedMessage(part, labels) {
                            val workspace = LocalChatWorkspacePictures.current
                            val passages = passageActions(item.text, item.messageId, labels, onQuote, replyMenu?.onReadSelection)
                            androidx.compose.runtime.CompositionLocalProvider(
                                LocalPassageActions provides passages, LocalAppStreaming provides item.streaming,
                            ) {
                                ChatMarkdown(
                                    labels = labels.markdown,
                                    text = part,
                                    modifier = Modifier.fillMaxWidth(),
                                    onLink = onLink,
                                    onImage = onImage,
                                    useReadingFont = useReplyReadingFont,
                                    workspaceImage = remember(workspace, item) {
                                        workspace?.let { source -> { url: String -> source.resolve(item, url) } }
                                    },
                                    visualStrings = if (item.settledReply && LocalChatPreferences.current.visualReplies)
                                        labels.visualStrings else null,
                                    onVisualDraft = onVisualDraft,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (slice?.end == null) ImageAttachments(item.images, labels, loadImage, onImageAttachment)
        if (slice?.end == null && item.interrupted) labels.visualStrings?.let { strings ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(DshIcons.Warning, null, Modifier.size(16.dp), tint = DshThemeTokens.colors.warning)
                Text(strings.chatInterrupted, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (slice?.end == null && !item.streaming && timeline.stamp == answerKey) item.time?.takeIf { it > 0 }?.let { time ->
            MessageStamp(time, item.model)
        }
        if (slice?.end == null && !item.streaming && !item.interrupted && item.seq != null && item.text.contains("action-card")) {
            replyMenu?.hostCard?.invoke(item)
        }
        if (slice?.end == null && showActions) ReplyActions(answerKey, item.text, labels, fork, onMenu = { menu = true },
            regenerate = regenerate, footnote = footnote) {
            replyActions?.invoke(item)
        }
        if (slice?.end == null) VersionNavigation(item.seq?.let { actions?.byReply?.get(it) }, labels.visualStrings, "$TIMELINE_ITEM_TAG-$answerKey")
    }
}

@Composable
private fun ProcessCard(
    itemKey: String,
    content: String,
    active: Boolean,
    labels: ChatTimelineLabels,
    onLink: (String) -> Unit,
    onImage: (String) -> Unit,
) {
    // Only the live preview folds automatically. Keep manual expansion through the reply.
    var expanded by rememberSaveable(itemKey) { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    TimelinePinnedBlock(expanded, Modifier.fillMaxWidth(), header = {
        val beforeToggle = rememberTimelineBlockToggle()
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp)
                .clickable {
                    if (expanded || !active) beforeToggle(expanded)
                    expanded = !expanded
                }.testTag("$TIMELINE_ITEM_TAG-$itemKey-thinking"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimelineGlyph(0xe053, muted)
            ChatShimmerText(
                if (active) labels.visualStrings?.chatThinkingActive ?: labels.thinking else labels.thinking,
                active = active, style = MaterialTheme.typography.labelLarge, color = muted, maxLines = 1,
            )
            if (!active && !expanded) {
                val preview = remember(content) { content.take(256).substringBefore('\n').replace("**", "").trim() }
                Text(preview, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodySmall,
                    color = DshThemeTokens.colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(DshIcons.ChevronRight, if (expanded) labels.collapse else labels.expand,
                Modifier.size(16.dp).rotate(if (expanded) 90f else 0f), tint = muted)
        }
    }, body = {
        ReasoningBody(content, active, expanded, labels.visualStrings) { display ->
            BoundedMessage(display, labels) {
                ChatMarkdown(labels = labels.markdown, text = display, modifier = Modifier.fillMaxWidth(),
                    onLink = onLink, onImage = onImage, secondary = true, useReadingFont = true)
            }
        }
        if (!expanded && active) {
            val preview = remember(content) { chatThinkingTail(content) }
            // Measure only the bounded tail. Place its last lines inside a clipped three-line window.
            val style = MaterialTheme.typography.bodySmall
            val height = with(androidx.compose.ui.platform.LocalDensity.current) { style.lineHeight.toDp() * 3 }
            Box(Modifier.fillMaxWidth().heightIn(max = height).clip(androidx.compose.ui.graphics.RectangleShape)) {
                Text(preview, Modifier.wrapContentHeight(align = Alignment.Bottom, unbounded = true),
                    style = style, color = muted)
            }
        }
    })
}

@Composable
private fun ToolMessage(
    item: ToolChatItem,
    groupedEdit: Boolean,
    pluginCard: ChatPluginToolCard?,
    brokenCard: Boolean,
    cardOutside: Boolean,
    timeline: ChatTimelineState,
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
    val plan = remember(item, labels.visualStrings) {
        labels.visualStrings?.let { planToolText(item, it) ?: teamToolText(item, it) }
    }
    val summary = remember(item, plan) {
        if (plan == null) chatToolSummary(item)
        else ChatToolSummary(plan.title, plan.summary.takeIf { it.isNotBlank() })
    }
    val changes = remember(item.callId, item.name, item.arguments, item.status, item.meta) { chatFileChanges(item) }
    var manual by rememberSaveable(key = itemKey) { mutableStateOf<Boolean?>(null) }
    val inlineCard = pluginCard?.takeUnless { cardOutside }
    val expanded = manual ?: (inlineCard != null)
    var showDetails by rememberSaveable(itemKey) { mutableStateOf(false) }
    val media = remember(item, workspaceCwd) { chatMediaResult(item, workspaceCwd) }
    val render = LocalMediaCard.current
    if (media != null && render != null) {
        render(media)
        return
    }
    val status = media?.status ?: item.status
    val replies = remember(item) { questionReplies(item) }
    val statusColor = when (status) {
        ToolStatus.FAILED, ToolStatus.DENIED -> DshThemeTokens.colors.danger
        ToolStatus.SUCCEEDED -> DshThemeTokens.colors.success
        ToolStatus.AWAITING_APPROVAL -> DshThemeTokens.colors.warning
        else -> DshThemeTokens.colors.info
    }
    val language = labels.visualStrings
    val command = if (expanded && language != null && plan == null && (inlineCard == null || showDetails)) {
        remember(item.name, item.arguments, item.meta) { item.toolCommand() }
    } else null
    val canonical = chatToolName(item.name)
    val terminal = command != null || canonical == "job_output"
    val images = remember(item) { item.resultParts.mapNotNull { (it as? ImagePart)?.attachment } }
    val inlineImages = item.status == ToolStatus.SUCCEEDED && pluginCard == null && media == null &&
        canonical in setOf("read", "read_image", "document_render")
    val heading = remember(item.name, item.arguments, language) {
        language?.let { toolHeading(item.name, it, item.arguments) }
    }
    val output = remember(item) { ToolOutput(item) }
    val children = LocalChatChildren.current
    val child = remember(item, children) { if (children == null) null else item.childId()?.takeIf { it in children.ids } }
    val icon = if (output.blocked) 0xe073 else heading?.icon ?: 0xe0b4
    val tone = heading?.tone?.takeUnless { output.blocked } ?: io.github.kouzakiumi.dsh_pocket.core.design.ToolTone.neutral
    val (baseFill, baseInk) = DshThemeTokens.colors.tool(tone)
    val isFailed = !output.blocked && (status == ToolStatus.FAILED || status == ToolStatus.DENIED)
    val fill = if (isFailed) DshThemeTokens.colors.danger.copy(alpha = 0.14f) else baseFill
    val ink = if (isFailed) DshThemeTokens.colors.danger else baseInk
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val trail = when {
        language == null -> labels.toolStatus[status] ?: labels.tool
        output.incomplete -> language.chatSearchIncomplete
        output.blocked || status == ToolStatus.SUCCEEDED -> null
        else -> labels.toolStatus[status] ?: labels.tool
    }
    val detail = when {
        output.blocked && language != null -> language.chatToolNeedsApproval
        replies.isNotEmpty() -> null
        media != null && language != null -> media.description(language)
        pluginCard?.title != null && (!expanded || cardOutside) -> pluginCard.title
        command?.text != null && summary.detail == toolSummaryLine(command.text) -> null
        else -> summary.detail
    }
    Surface(modifier = Modifier.fillMaxWidth(), color = androidx.compose.ui.graphics.Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface) {
        TimelinePinnedBlock(expanded, spacing = 6.dp, header = {
            val beforeToggle = rememberTimelineBlockToggle()
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 32.dp)
                    .clickable(enabled = child == null || children?.enabled == true) {
                        if (child != null && children?.open?.invoke(child) == true) return@clickable
                        beforeToggle(expanded)
                        manual = !expanded
                        onTool?.invoke(item)
                    }
                    .semantics { stateDescription = when {
                        child != null && language != null -> language.chatSubagent
                        expanded -> labels.collapse
                        else -> labels.expand
                    } }
                    .testTag("$TIMELINE_ITEM_TAG-$itemKey-tool"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TimelineGlyph(icon, ink, fill)
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val title = heading?.label ?: summary.title
                    ChatShimmerText(text = title.takeUnless { it.isBlank() || it == "other" } ?: labels.tool,
                        active = status == ToolStatus.RUNNING || status == ToolStatus.STREAMING, exclusive = false,
                        color = muted,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!detail.isNullOrBlank()) {
                        Text("·", color = muted, style = MaterialTheme.typography.bodySmall)
                        Text(detail, Modifier.weight(1f), color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = if (output.code && !output.blocked)
                                DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall)
                            else MaterialTheme.typography.bodySmall)
                    }
                }
                if (trail != null) Text(trail, Modifier.widthIn(max = 110.dp), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                    color = if (output.incomplete) DshThemeTokens.colors.warning else statusColor)
                else if (changes.isNotEmpty() && changes.all { it.added != null && it.removed != null }) {
                    Text("+" + changes.sumOf { it.added!!.toLong() }, style = MaterialTheme.typography.labelSmall,
                        color = DshThemeTokens.colors.success)
                    Text("-" + changes.sumOf { it.removed!!.toLong() }, style = MaterialTheme.typography.labelSmall,
                        color = DshThemeTokens.colors.danger)
                }
                Icon(DshIcons.ChevronRight, null, Modifier.size(16.dp).rotate(if (child == null && expanded) 90f else 0f),
                    tint = muted)
            }
        }) {
            media?.files?.forEach { path ->
                TextButton(onClick = { onWorkspaceFile?.invoke(path) }, enabled = onWorkspaceFile != null) {
                    Text(path, Modifier.fillMaxWidth(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (replies.isNotEmpty()) QuestionReceipt(replies, labels)
            if (!groupedEdit && changes.isNotEmpty()) {
                FileChangeCard(itemKey, changes, labels, onFileChange, timeline)
            }
            if (expanded && inlineCard != null) {
                inlineCard.content()
                TextButton(
                    onClick = { if (!showDetails) timeline.holdExpansion(); showDetails = !showDetails },
                    modifier = Modifier.testTag("$TIMELINE_ITEM_TAG-$itemKey-tool-details")
                        .semantics { stateDescription = if (showDetails) labels.collapse else labels.expand },
                ) {
                    Text(language?.commonDetails ?: labels.tool)
                    Icon(DshIcons.ChevronRight, null, Modifier.size(16.dp).rotate(if (showDetails) 90f else 0f))
                }
            }
            if (expanded && (inlineCard == null || showDetails)) {
                if (brokenCard && language != null) {
                    Text(language.plugViewInvalid, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                val preview = remember(item, plan, pluginCard, changes) {
                    if (plan == null && pluginCard == null) item.codePreview(output.text, changes) else null
                }
                val path = preview?.path?.takeIf { labels.visualStrings != null && canonical != "apply_patch" }
                val suppressPatchArgs = canonical == "apply_patch" && changes.isNotEmpty()
                val arguments = if (suppressPatchArgs && plan == null) "" else {
                    plan?.arguments?.takeIf { it.isNotBlank() || plan.omitEmptyArguments } ?: path ?: item.arguments
                }
                if (command != null && language != null) {
                    command.description?.let { description ->
                        val label = remember(description) { chatMaskedText(description) }
                        BoundedMessage(label, labels) {
                            Text(label, style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                    }
                    command.text?.let { ChatToolInput(it, language, command = true) }
                    command.parameters?.let { ChatToolInput(it, language, command = false) }
                } else if (arguments.isNotBlank() && arguments != "{}") {
                    if (language != null && plan == null) {
                        if (path != null) {
                            val maskedPath = remember(path) { chatMaskedText(path) }
                            BoundedMessage(maskedPath, labels) {
                                SelectionContainer {
                                    Text(
                                        text = maskedPath,
                                        style = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall),
                                        color = muted,
                                    )
                                }
                            }
                        } else {
                            val formattedArgs = remember(arguments) { formatToolArguments(arguments) }
                            if (formattedArgs.isNotEmpty()) {
                                TerminalSection(language.activityStepArguments, formattedArgs, language)
                            }
                        }
                    } else {
                        val maskedArgs = remember(arguments) { chatMaskedText(arguments) }
                        BoundedMessage(maskedArgs, labels) {
                            SelectionContainer {
                                Text(
                                    text = maskedArgs,
                                    style = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (!inlineImages) ImageAttachments(images, labels, loadImage, onImageAttachment)
                item.resultParts.filterIsInstance<FilePart>().forEach { part ->
                    FileAttachmentTile(
                        file = part.attachment,
                        label = labels.file,
                        onClick = onFileAttachment?.let { callback -> { callback(part.attachment) } },
                    )
                }
                if (plan != null && plan.result.isNotBlank()) {
                    BoundedMessage(plan.result, labels) {
                        SelectionContainer { Text(plan.result, style = MaterialTheme.typography.bodySmall) }
                    }
                } else if (language != null && preview?.replacesResult != true) {
                    val failed = item.status == ToolStatus.FAILED
                    val jsonOutput = remember(output.text, output.code, canonical, terminal) {
                        if (!terminal && !output.code && canonical != "apply_patch") prettyJsonPayload(output.text) else null
                    }
                    when {
                        output.text.isNotBlank() && (terminal || output.code || canonical == "apply_patch" || failed || jsonOutput != null) ->
                            TerminalSection(
                                title = if (failed) language.activityStepError else if (terminal) language.activityOutput else language.activityStepResult,
                                text = jsonOutput ?: output.text,
                                s = language,
                                ansi = jsonOutput == null,
                                error = failed,
                            )
                        output.text.isNotBlank() -> {
                            val maskedCopy = remember(output.text) { chatMaskedText(output.text) }
                            ToolSectionCard(language.activityStepResult, maskedCopy, language) {
                                BoundedMessage(output.text, labels, maskPreview = true) {
                                    ChatMarkdown(
                                        labels = labels.markdown,
                                        text = output.text,
                                        modifier = Modifier.fillMaxWidth(),
                                        onLink = onLink,
                                        onImage = onImage,
                                        useReadingFont = true,
                                    )
                                }
                            }
                        }
                        item.status == ToolStatus.DENIED && item.failure == null ->
                            Text(language.activityStepDeclined, style = MaterialTheme.typography.bodySmall, color = muted)
                        item.failure == null && item.resultParts.none { it is ImagePart || it is FilePart } &&
                            item.status in setOf(ToolStatus.SUCCEEDED, ToolStatus.FAILED, ToolStatus.CANCELLED) ->
                            Text(language.activityStepNoOutput, style = MaterialTheme.typography.bodySmall, color = muted)
                    }
                } else if (language != null && terminal && preview?.replacesResult == true) {
                    Text(language.activityOutput, style = MaterialTheme.typography.labelLarge, color = muted)
                } else if (output.text.isNotBlank() && preview?.replacesResult != true) {
                    BoundedMessage(output.text, labels, maskPreview = true) {
                        val maskedOutput = remember(output.text) { chatMaskedText(output.text) }
                        if (output.code || canonical == "apply_patch" || item.status == ToolStatus.FAILED) {
                            val colors = DshThemeTokens.colors
                            val outInk = if (item.status == ToolStatus.FAILED) colors.danger else colors.codeWellFg
                            val literal = remember(maskedOutput, outInk, colors.ansi) {
                                SessionOutputText.parseAnsi(maskedOutput, outInk.toArgb(), colors.ansi.map { it.toArgb() }.toIntArray())
                            }
                            SelectionContainer {
                                Text(literal, color = outInk, style = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall))
                            }
                        } else ChatMarkdown(
                            labels = labels.markdown,
                            text = output.text,
                            modifier = Modifier.fillMaxWidth(),
                            onLink = onLink,
                            onImage = onImage,
                            useReadingFont = true,
                        )
                    }
                }
                if (preview != null) {
                    BoundedMessage(preview.block.code, labels) {
                        SelectionContainer { MarkdownCodeBlock(preview.block, labels.markdown, preview.firstLine) }
                    }
                }
                val originalArgs = command?.original != null || path != null || plan?.arguments?.isNotBlank() == true ||
                    (suppressPatchArgs && item.arguments.isNotBlank())
                val originalResult = plan?.result?.isNotBlank() == true ||
                    (preview?.replacesResult == true && output.text.isNotBlank() && preview.block.code != output.text)
                if (labels.visualStrings != null && (originalArgs || originalResult || plan?.receipt != null)) {
                    val strings = labels.visualStrings
                    var original by rememberSaveable(itemKey) { mutableStateOf(false) }
                    TextButton(onClick = { timeline.holdExpansion(); original = !original },
                        modifier = Modifier.testTag("$TIMELINE_ITEM_TAG-$itemKey-" + if (plan != null) "plan-wire" else "code-wire")) {
                        Text(if (original) labels.collapse else strings.chatViewOriginal)
                    }
                    if (original) for ((name, raw) in listOf(
                        strings.chatParameters to (command?.original ?: item.agentShellInput?.arguments ?: item.arguments)
                            .takeIf { originalArgs },
                        strings.chatResult to item.resultText.takeIf { originalResult },
                        strings.timelineTaskReceipt to plan?.receipt,
                    )) {
                        if (raw.isNullOrBlank()) continue
                        if (terminal) {
                            TerminalSection(name, raw, strings)
                            continue
                        }
                        val maskedRaw = remember(raw) { chatMaskedText(raw) }
                        ToolSectionCard(name, maskedRaw, strings) {
                            BoundedMessage(raw, labels, maskPreview = true) {
                                SelectionContainer {
                                    Text(maskedRaw, style = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.bodySmall))
                                }
                            }
                        }
                    }
                }
                item.failure?.let { failure ->
                    val message = listOf(failure.name, failure.code, failure.reason)
                        .filterNot { it.isNullOrBlank() || (output.text.isNotBlank() && it == output.text) }.joinToString(" · ")
                    if (message.isNotBlank()) Text(
                        text = chatMaskedText(message),
                        style = MaterialTheme.typography.bodySmall,
                        color = DshThemeTokens.colors.danger,
                    )
                }
            }
            if (inlineImages) {
                ImageAttachments(images, labels, loadImage, onImageAttachment)
                if (images.isEmpty() && canonical == "read_image") ToolWorkspaceImage(item, labels)
            }
        }
    }
}

fun ChatMediaResult.description(strings: L10n): String = with(strings) {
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
    val summary = labels.visualStrings?.let { item.summary(it) } ?: item.text
    val details = item.failure?.let { (it.code + "\n" + it.message).trim() } ?: item.details
        ?: item.text.takeIf { isError && !item.needsAgentAuthentication && it != summary }
    var expanded by remember(item) { mutableStateOf(false) }
    val children = LocalChatChildren.current
    val child = item.senderSessionId
    val action = if (item.kind == "subagent-settled" && child != null && children != null && child in children.ids &&
        labels.visualStrings != null) TurnAction(labels.visualStrings.chatSubagent, children.enabled) { children.open(child) }
        else labels.turnAction?.invoke(item)
    val ink = if (isError) colors.danger else colors.textTertiary
    TimelinePinnedBlock(expanded, Modifier.fillMaxWidth(), header = {
        val beforeToggle = rememberTimelineBlockToggle()
        Row(Modifier.fillMaxWidth().clickable(enabled = details != null || onNotice != null) {
            if (details != null) {
                beforeToggle(expanded)
                expanded = !expanded
            }
            onNotice?.invoke(item)
        }.testTag("$TIMELINE_ITEM_TAG-$itemKey-notice").padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TimelineGlyph(item.glyph, ink, description = labels.notice)
            Column(Modifier.weight(1f)) {
                BoundedMessage(summary, labels) {
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = ink)
                }
            }
            if (details != null) Icon(DshIcons.ChevronRight, if (expanded) labels.collapse else labels.expand,
                Modifier.size(16.dp).rotate(if (expanded) 90f else 0f), tint = ink)
            if (action != null) androidx.compose.material3.TextButton(
                onClick = action.invoke, enabled = action.enabled,
                modifier = Modifier.testTag("$TIMELINE_ITEM_TAG-$itemKey-recover")
            ) { Text(action.label) }
        }
    }, body = {
        if (expanded && details != null) {
            Column(Modifier.padding(start = 32.dp, top = 4.dp)) {
                BoundedMessage(details, labels) {
                    SelectionContainer {
                        Text(details, style = MaterialTheme.typography.bodySmall, color = colors.textTertiary)
                    }
                }
            }
        }
    })
}

internal val LocalDiffSelection = androidx.compose.runtime.compositionLocalOf<((ChatDiffSelection) -> Unit)?> { null }

@Composable
internal fun FileChangeCard(
    itemKey: String,
    changes: List<ChatFileChange>,
    labels: ChatTimelineLabels,
    onFileChange: ((ChatFileChange) -> Unit)?,
    timeline: ChatTimelineState? = null,
) {
    if (changes.isEmpty()) return
    val colors = DshThemeTokens.colors
    val surfaces = DshThemeTokens.surfaces
    val s = labels.visualStrings
    val select = LocalDiffSelection.current
    val canOpen = onFileChange != null || select != null
    val group = changes.size > 1
    // Keep multi-file cards folded by default; a manual toggle survives live updates.
    var disclosure by rememberSaveable(itemKey) { mutableStateOf<Boolean?>(null) }
    val expanded = !group || (disclosure ?: false)
    val totals = remember(changes) {
        if (changes.size > 1 && changes.all { file -> file.added != null && file.removed != null &&
            file.hunks.isNotEmpty() && file.hunks.none { it.limited } }) {
            changes.sumOf { it.added!!.toLong() } to changes.sumOf { it.removed!!.toLong() }
        } else null
    }
    fun open(index: Int) {
        if (select != null) select(ChatDiffSelection(changes, index)) else onFileChange?.invoke(changes[index])
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = DshThemeTokens.style.groupShape(),
        border = androidx.compose.foundation.BorderStroke(DshThemeTokens.style.borderWidth, surfaces.card.hairline),
        color = surfaces.card.effectiveFill(surfaces.blurEnabled),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        TimelinePinnedBlock(expanded && group, header = {
            if (!group) return@TimelinePinnedBlock
            val beforeToggle = rememberTimelineBlockToggle()
            val toggle = Modifier
                .testTag("$TIMELINE_ITEM_TAG-$itemKey-changes-toggle")
                .clickable(onClickLabel = if (expanded) labels.collapse else labels.expand) {
                    beforeToggle(expanded)
                    disclosure = !expanded
                }
            Row(Modifier.fillMaxWidth().then(toggle).heightIn(min = 48.dp)
                .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimelineGlyph(0xe091, colors.textTertiary)
                Text(s?.chatChangedFiles(changes.size.toLong()) ?: labels.changedFiles,
                    modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                if (totals != null) {
                    Text("+" + totals.first, color = colors.diffAddFg, style = MaterialTheme.typography.labelMedium)
                    Text("−" + totals.second, color = colors.diffDelFg, style = MaterialTheme.typography.labelMedium)
                }
                Icon(DshIcons.ChevronRight, null, Modifier.size(18.dp).rotate(if (expanded) 90f else 0f),
                    tint = colors.textTertiary)
            }
        }, body = {
            if (!expanded) return@TimelinePinnedBlock
            var limit by rememberSaveable(itemKey) { androidx.compose.runtime.mutableIntStateOf(3) }
            val shown = changes.take(if (select == null) limit else 3)
            shown.forEachIndexed { index, change ->
                val path = change.path.replace('\\', '/')
                val name = path.substringAfterLast('/').ifBlank { change.path }
                val dir = path.substringBeforeLast('/', "")
                val operation = when {
                    change.created -> labels.created
                    change.deleted -> labels.deleted
                    else -> labels.modified
                }
                val context = androidx.compose.ui.platform.LocalContext.current
                @Suppress("DEPRECATION")
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                val action = if (!canOpen) Modifier else Modifier.combinedClickable(
                    onClick = { open(index) }, onLongClickLabel = s?.activityDiffCopyPath,
                    onLongClick = s?.let { strings -> ({
                        val message = try {
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(change.path))
                            strings.chatPathCopied
                        } catch (_: RuntimeException) { strings.commonFailedTryAgain }
                        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
                    }) },
                )
                Row(Modifier.fillMaxWidth().then(action)
                    .testTag("$TIMELINE_ITEM_TAG-$itemKey-file-$index-${change.path.hashCode()}")
                    .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TimelineGlyph(0xe04c, colors.textTertiary)
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (dir.isEmpty()) operation else "$operation · $dir",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val counts = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.labelMedium)
                    change.added?.let { Text("+$it", style = counts, color = colors.diffAddFg) }
                    change.removed?.let { Text("−$it", style = counts, color = colors.diffDelFg) }
                    if (canOpen) Icon(DshIcons.ChevronRight, null, Modifier.size(16.dp), tint = colors.textTertiary)
                }
            }
            val more = (changes.size - shown.size).toLong()
            if (group && s != null && select != null) {
                TextButton(onClick = { open(0) }, shape = DshThemeTokens.style.pillShape(40f), modifier = Modifier.fillMaxWidth()
                    .testTag("$TIMELINE_ITEM_TAG-$itemKey-view-changes")
                    .semantics { contentDescription = if (more > 0) s.chatViewMoreChanges(more) else s.chatViewChanges }) {
                    Text(s.chatViewChanges)
                    if (more > 0) Text(s.chatMoreFiles(more), Modifier.padding(start = 8.dp))
                }
            } else if (more > 0) {
                TextButton({ timeline?.holdExpansion(); limit += 10 },
                    modifier = Modifier.fillMaxWidth().testTag("$TIMELINE_ITEM_TAG-$itemKey-more-files"),
                    shape = DshThemeTokens.style.pillShape(40f)) {
                    Text(s?.chatMoreFiles(more) ?: labels.expand)
                }
            }
        })
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ImageAttachments(
    images: List<ImageAttachment>,
    labels: ChatTimelineLabels,
    loadImage: (suspend (ImageAttachment) -> ByteArray)?,
    onClick: ((ImageAttachment) -> Unit)?,
    alignEnd: Boolean = false,
) {
    if (images.isEmpty()) return
    val gallery = LocalChatPictures.current
    val canHold = labels.visualStrings != null && LocalVisualImageActions.current != null
    fun show(index: Int, menu: Boolean) {
        if (loadImage == null || gallery == null) return
        gallery(ChatPictureSelection(images.map { part ->
            ChatPictureSource(part.name ?: labels.image) { loadImage(part) }
        }, index, menu))
    }
    @Composable fun Thumb(index: Int) {
        val image = images[index]
        val open: (() -> Unit)? = when {
            onClick != null -> ({ onClick(image) })
            loadImage != null && gallery != null -> ({ show(index, false) })
            else -> null
        }
        val hold: (() -> Unit)? = if (canHold && gallery != null && loadImage != null) ({ show(index, true) }) else null
        ImageAttachmentTile(index, image, labels.image, loadImage, images.size == 1, open, hold)
    }
    // Normal messages follow the original 4 dp wrap. Keep oversized imported tool runs lazy.
    if (images.size <= MaxChatImages) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp, if (alignEnd) Alignment.End else Alignment.Start),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            images.indices.forEach { Thumb(it) }
        }
    } else LazyRow(Modifier.preferHorizontalChild(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items(images.size) { Thumb(it) }
    }
}

@Composable
private fun ImageAttachmentTile(
    index: Int,
    image: ImageAttachment,
    label: String,
    loadImage: (suspend (ImageAttachment) -> ByteArray)?,
    single: Boolean,
    onClick: (() -> Unit)?,
    onHold: (() -> Unit)?,
): Unit = key(loadImage, image.attachmentId) {
    val side = if (single) 208.dp else 88.dp
    val thumbnail = attachmentBitmap(image, loadImage, with(LocalDensity.current) { side.roundToPx().coerceIn(1, 1024) })
    val width = image.width?.takeIf { it > 0 }
    val height = image.height?.takeIf { it > 0 }
    val aspect = if (single && width != null && height != null) width.toFloat() / height else 1f
    val modifier = Modifier
        .size(width = (side * minOf(aspect, 1f)).coerceAtLeast(1.dp),
            height = (side / maxOf(aspect, 1f)).coerceAtLeast(1.dp))
        .clip(DshThemeTokens.style.cardShape())
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .testTag("attachment-thumb-$index")
        .then(if (onClick != null) Modifier.combinedClickable(onClick = onClick,
            onLongClick = onHold.takeIf { thumbnail != null }) else Modifier)
    if (thumbnail != null) {
        Image(thumbnail.asImageBitmap(), label, modifier, contentScale = if (single) ContentScale.Fit else ContentScale.Crop)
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
        shape = MaterialTheme.shapes.small,
        color = DshThemeTokens.surfaces.let { it.card.effectiveFill(it.blurEnabled) },
        border = androidx.compose.foundation.BorderStroke(DshThemeTokens.style.borderWidth,
            DshThemeTokens.surfaces.card.hairline),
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

@Composable
private fun ChatTypingIndicator(label: String) {
    val animated = LocalChatPreferences.current.animations && systemMotionAllowed()
    val dotColor = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .padding(vertical = 8.dp, horizontal = 4.dp)
            .semantics(mergeDescendants = true) { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (animated) {
            val transition = rememberInfiniteTransition(label = "typing")
            val phase by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1200, easing = LinearEasing),
                ),
                label = "typingPhase",
            )
            repeat(3) { index ->
                val wave = ((phase - index * 0.18f + 1f) % 1f)
                val alpha = if (wave < 0.5f) 0.3f + (wave * 2f) * 0.7f else 1f - ((wave - 0.5f) * 2f) * 0.7f
                Box(Modifier.size(7.dp).background(dotColor.copy(alpha = alpha), androidx.compose.foundation.shape.CircleShape))
            }
        } else {
            repeat(3) { index ->
                val alpha = 0.45f + index * 0.2f
                Box(Modifier.size(7.dp).background(dotColor.copy(alpha = alpha), androidx.compose.foundation.shape.CircleShape))
            }
        }
    }
}

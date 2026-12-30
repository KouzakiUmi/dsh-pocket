package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeShapeSpec
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeTurnDivider
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.ContinuedQuestion
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostOutcome
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.core.protocol.QuestionAnswer
import io.github.kouzakiumi.dsh_pocket.core.protocol.QuestionTimeoutListener
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.FileAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.ImageAttachment
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeBackgroundTask
import io.github.kouzakiumi.dsh_pocket.nativeclient.NoticeChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserQuestionRequestedEvent
import java.io.Closeable

/** Host request callbacks needed to render approvals/questions inline in the timeline. */
public class ChatTimelineRequestActions(
    public val requests: List<PendingHostRequest>,
    public val continued: List<ContinuedQuestion>,
    public val enabled: Boolean,
    public val strings: L10n,
    public val draftStore: QuestionDraftStore? = null,
    public val onQuestionEdit: (PendingHostRequest) -> Unit = {},
    public val onAllowForChat: ((PendingHostRequest) -> Unit)? = null,
    public val onRespond: (PendingHostRequest, HostOutcome) -> Unit,
    public val onAnswerContinued: (ContinuedQuestion, List<QuestionAnswer>) -> Unit = { _, _ -> },
    public val onHold: (suspend (PendingHostRequest) -> Boolean)? = null,
    public val watchTimeout: ((PendingHostRequest, QuestionTimeoutListener) -> Closeable?)? = null,
    public val claimWait: ((PendingHostRequest, QuestionTimeoutListener) -> Closeable?)? = null,
    public val busyResetToken: Any? = null,
)

/** Caller-supplied copy. No user-visible string is hard-coded in the timeline. */
data class ChatTimelineLabels(
    val fork: String,
    val edit: String,
    val quote: String,
    val thinking: String,
    val tool: String,
    val notice: String,
    val process: String,
    val changedFiles: String,
    val created: String,
    val modified: String,
    val deleted: String,
    val image: String,
    val file: String,
    val attachment: String,
    val streaming: String,
    val expand: String,
    val collapse: String,
    val toolStatus: Map<ToolStatus, String>,
    val markdown: ChatMarkdownLabels = ChatMarkdownLabels(),
    val fullText: String = expand,
    val close: String = collapse,
    val visualStrings: L10n? = null,
    val turnAction: ((NoticeChatItem) -> TurnAction?)? = null,
    val editAsDraft: Boolean = false,
)

/** A prepend must use the same frame for row indices, turn boundaries and artifacts.
 * requestScrollToItem cancels an active gesture. Hold only an incoming history page
 * until the finger and its fling have settled, then anchor the latest measured row.
 * Ordinary stream deltas do not enter this path. */
private class TimelinePage(
    val items: List<ChatItem>,
    val layout: ChatTurnLayout?,
    val artifacts: TurnArtifactCards?,
    val footnotes: ChatTurnFootnotes?,
    val header: (@Composable () -> Unit)?,
)

@Composable
private fun ChatTimelineState.presentPage(incoming: TimelinePage): TimelinePage {
    val last = remember(this) { object { var shown = incoming } }
    val first = last.shown.items.firstOrNull()?.key
    val changed = first != incoming.items.firstOrNull()?.key || (last.shown.header == null) != (incoming.header == null)
    if (first != null && changed && incoming.items.any { it.key == first } &&
        (touching || listState.isScrollInProgress)) {
        return last.shown
    }
    SideEffect { last.shown = incoming }
    return incoming
}

/**
 * Native chat transcript backed by one LazyColumn.
 *
 * Stable keys preserve the first visible row when older history is prepended.
 * While pinned, streaming updates scroll to the true end; a user drag locks the
 * current reading position until the reader returns to the bottom.
 */
@Composable
fun ChatTimeline(
    items: List<ChatItem>,
    labels: ChatTimelineLabels,
    modifier: Modifier = Modifier,
    state: ChatTimelineState = rememberChatTimelineState(),
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    onFork: ((AssistantChatItem) -> Unit)? = null,
    onEdit: ((UserChatItem) -> Unit)? = null,
    onQuote: ((String) -> Unit)? = null,
    onLink: (String) -> Unit = {},
    onImage: (String) -> Unit = {},
    onTool: ((ToolChatItem) -> Unit)? = null,
    onNotice: ((NoticeChatItem) -> Unit)? = null,
    onFileChange: ((ChatFileChange) -> Unit)? = null,
    onImageAttachment: ((ImageAttachment) -> Unit)? = null,
    onFileAttachment: ((FileAttachment) -> Unit)? = null,
    loadImage: (suspend (ImageAttachment) -> ByteArray)? = null,
    replyActions: (@Composable (AssistantChatItem) -> Unit)? = null,
    visualOwner: AssistantChatItem? = null,
    onVisualDraft: ((String) -> Unit)? = null,
    workspaceCwd: String? = null,
    onWorkspaceFile: ((String) -> Unit)? = null,
    turnFootnotes: ChatTurnFootnotes? = null,
    replyMenu: ChatReplyMenu? = null,
    reader: ChatReaderSource? = null,
    peerSelf: String = "dsh",
    historyHeader: (@Composable () -> Unit)? = null,
    backgroundTasks: List<NativeBackgroundTask> = emptyList(),
    requestActions: ChatTimelineRequestActions? = null,
    pendingPrompts: List<ChatPendingPrompt> = emptyList(),
    pendingHandlers: ChatPendingPromptHandlers? = null,
    diffOwner: Any? = reader?.takeIf { it.agent }?.owner,
) {
    var previousKeys by remember(state) { mutableStateOf(emptyList<String>()) }
    var previousSource by remember(state) { mutableStateOf(emptyList<String>()) }
    val turnsForItems = LocalChatTurnLayout.current?.takeIf { it.items === items }
    val cardsForItems = LocalTurnArtifactCards.current
    val page = state.presentPage(remember(items, turnsForItems, cardsForItems, turnFootnotes, historyHeader) {
        TimelinePage(items, turnsForItems, cardsForItems, turnFootnotes, historyHeader)
    })
    val source = remember(state, page.items) { chatTimelineKeys(page.items, previousSource) }
    val layout = page.layout
    var expanded by rememberSaveable(state) { mutableStateOf(arrayListOf<String>()) }
    val batch = remember(state) { mutableStateOf<ToolBatch?>(null) }
    val turns = layout?.turns.orEmpty()
    // Ignore changes to a streaming text chunk. Tool dispatch/results and durable turn
    // boundaries can change visibility even when the transcript keys stay the same.
    val tools = remember(page.items) { page.items.filterIsInstance<ToolChatItem>() }
    val resolveCard = LocalChatPluginToolCard.current
    val cache = remember(resolveCard) { java.util.WeakHashMap<ToolChatItem, ChatPluginToolCard?>() }
    val cards = remember(tools, resolveCard) {
        buildMap<ToolChatItem, ChatPluginToolCard?> {
            if (resolveCard != null) for (tool in tools) {
                val raw = tool.pluginView() ?: continue
                if (!cache.containsKey(tool)) cache[tool] = resolveCard(raw)
                put(tool, cache[tool])
            }
        }
    }
    val questions = remember(tools) { peerQuestions(tools) }
    val running = layout?.running ?: reader?.running ?: false
    val history = remember(page.items, running) { VisualReplyHistory(page.items, running) }
    val partitions = remember(state) { java.util.WeakHashMap<AssistantChatItem, List<ReplySlice>>() }
    val slices = remember(page.items, source) {
        buildMap<Int, List<ReplySlice>> {
            page.items.forEachIndexed { index, item ->
                if (item is AssistantChatItem && item.text.length >= 96) {
                    val key = source[index]
                    val cached = partitions[item]
                    val parts = if (cached != null && (cached.isEmpty() || cached.first().owner == key)) cached
                        else replySlices(key, item.text).also { partitions[item] = it }
                    if (parts.isNotEmpty()) put(index, parts)
                }
            }
        }
    }
    val artifacts = page.artifacts
    val ends = artifacts?.ends.orEmpty()
    val display = remember(source, tools, turns, running, layout?.foldCompletedTurns, layout?.saved,
        expanded, ends, cards, page.header != null, slices) {
        timelineRows(page.items, source, turns, running, layout?.foldCompletedTurns == true,
            expanded.toSet(), batch.value, ends, cards, withHistory = page.header != null, slices = slices, saved = layout?.saved)
    }
    val keys = display.keys
    val arrivals = remember(state, source, display) {
        TimelineArrivals(newTimelineRows(previousSource, previousKeys, source, display))
    }
    val footers = remember(display, page.footnotes) { display.hiddenFooters(page.items, page.footnotes) }
    SideEffect {
        previousSource = source
        previousKeys = keys
        batch.value = display.liveBatch
        state.updateRows(source, display, arrivals.order.size, page.items.lastOrNull())
    }

    val density = LocalDensity.current.density
    val fluid = currentChatMotion().fluid
    LaunchedEffect(state, density, fluid) { state.followLayouts(density, fluid) }
    val keyboard = LocalSoftwareKeyboardController.current
    val gestures = remember(state, keyboard) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                // Unconsumed overscroll isn't a drag through the transcript.
                if (source == NestedScrollSource.UserInput && consumed.y != 0f && state.onListDrag()) {
                    keyboard?.hide()
                }
                return Offset.Zero
            }
        }
    }

    val openReader = rememberOpenChatReader(reader, page.items, labels.visualStrings, onQuote)
    val style = DshThemeTokens.style
    val turnDivider = style.components.turnDivider
    val dividerColor = MaterialTheme.colorScheme.outlineVariant
    fun gapBefore(position: Int): Float {
        val row = display.rows[position]
        val previous = display.rows.getOrNull(position - 1)
        return timelineRowTopGapDp(row, page.items.getOrNull(row.source), previous,
            previous?.let { page.items.getOrNull(it.source) }, style.shapes)
    }
    val screenDensity = LocalDensity.current
    val gaps = remember(display, screenDensity, style.shapes) {
        display.openBlocks.associate { block -> block.first to with(screenDensity) { gapBefore(block.first).dp.roundToPx() } }
    }
    fun toggle(key: String) {
        if (key !in expanded) state.holdExpansion()
        expanded = ArrayList(expanded).apply { if (!remove(key)) add(key) }
    }
    val attachedApprovalIds = remember(page.items) {
        page.items.filterIsInstance<ToolChatItem>().mapNotNull { it.pendingApproval?.eventId }.toSet()
    }
    val orphanApprovals = requestActions?.requests?.filter { ticket ->
        val event = ticket.event as? ApprovalRequestedEvent
        event != null && event.request.eventId !in attachedApprovalIds
    }.orEmpty()
    val questionRequests = requestActions?.requests?.filter { it.event is UserQuestionRequestedEvent }.orEmpty()
    TimelinePictureScope(state, loadImage, labels.visualStrings, openReader,
        diffOwner = diffOwner.takeIf { onFileChange == null }, current = reader?.current) {
        TimelineDisclosureList(
            modifier = modifier, padding = contentPadding, display = display, labels = labels,
            gaps = gaps, collapse = { key, inset ->
                if (key in expanded) {
                    state.holdCollapsedHeader(key, inset)
                    toggle(key)
                }
            },
            listModifier = Modifier
                .fillMaxSize()
                .testTag(TIMELINE_TAG)
                .nestedScroll(gestures)
                .pointerInput(state) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        state.beginTouch()
                        try {
                            while (awaitPointerEvent().changes.any { it.pressed }) Unit
                        } finally {
                            state.touching = false
                        }
                    }
                },
            state = state.listState,
        ) { pinned ->
            itemsIndexed(
                items = display.rows,
                key = { index, _ -> keys[index] },
                contentType = { _, row -> when {
                    row.source < 0 -> "history"
                    row.disclosure != null -> "disclosure"
                    row.cardOnly != null -> "tool-card"
                    row.peerTalk != null -> "peer-talk"
                    row.artifactEnd != null -> "artifacts"
                    row.changes != null -> "files"
                    else -> page.items[row.source].contentType()
                } },
            ) { position, row ->
                val index = row.source
                val item = page.items.getOrNull(index)
                val summary = row.disclosure
                if (item == null) page.header?.invoke()
                else TimelineEntry(arrivals, row.key, item is UserChatItem, state) {
                    val previousRow = display.rows.getOrNull(position - 1)
                    val previousItem = previousRow?.source?.takeIf { it >= 0 }?.let(page.items::getOrNull)
                    val topGap = gapBefore(position)
                    val showTurnDivider = turnDivider != ThemeTurnDivider.none &&
                        item is UserChatItem && previousItem != null && previousItem !is UserChatItem
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (showTurnDivider) Box(
                            Modifier.fillMaxWidth().heightIn(min = topGap.dp.coerceAtLeast(12.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            TurnDividerMark(
                                turnDivider, dividerColor,
                                Modifier.fillMaxWidth().widthIn(max = DshSpace.readingWidth)
                                    .padding(horizontal = style.shapes.gutter.dp).height(12.dp)
                                    .testTag("chat-turn-divider"),
                            )
                        } else if (topGap > 0f) {
                            Spacer(Modifier.height(topGap.dp))
                        }
                        if (row.cardOnly != null) {
                            row.cardOnly.content()
                        } else if (row.peerTalk != null) {
                            Column {
                                PeerTalkRow(row.peerTalk, peerSelf, labels, onLink, onImage) { state.holdExpansion() }
                                footers[position]?.let { label -> labels.visualStrings?.let { TurnLabel(label, it) } }
                            }
                        } else if (row.artifactEnd != null) {
                            artifacts?.render?.invoke(row.artifactEnd)
                        } else if (row.changes != null) {
                            TimelineChanges(row.key, row.changes, labels, onFileChange, state)
                        } else if (summary != null) {
                            val open = row.key in expanded
                            TimelineDisclosureRow(summary, row.key, open, labels, footers[position],
                                pinnedElsewhere = open && pinned.value.any { it.first == position },
                                trailing = { ToolImageStrip(summary, labels, loadImage, onImageAttachment) },
                            ) { toggle(row.key) }
                        } else CompositionLocalProvider(LocalVisualInteraction provides history[index]) {
                            ChatTimelineItem(
                                item = item,
                                peerQuestions = questions,
                                itemKey = row.key,
                                hideReasoning = row.hideReasoning,
                                groupedEdit = row.groupedEdit,
                                pluginCard = if (item is ToolChatItem) cards[item] else null,
                                brokenCard = item is ToolChatItem && item in cards && cards[item] == null,
                                cardOutside = row.cardOutside,
                                slice = row.slice,
                                timeline = state,
                                showActions = item is AssistantChatItem && page.items.endsReply(index),
                                labels = labels,
                                onFork = onFork,
                                onEdit = onEdit,
                                onQuote = onQuote,
                                onLink = onLink,
                                onImage = onImage,
                                onTool = onTool,
                                onNotice = onNotice,
                                onFileChange = onFileChange,
                                workspaceCwd = workspaceCwd,
                                onWorkspaceFile = onWorkspaceFile,
                                onImageAttachment = onImageAttachment,
                                onFileAttachment = onFileAttachment,
                                loadImage = loadImage,
                                replyActions = replyActions,
                                replyMenu = replyMenu,
                                footnote = if (row.slice?.end == null) page.footnotes?.forItem(item) else null,
                                onVisualDraft = if (item === visualOwner) onVisualDraft else null,
                            )
                        }
                        if (requestActions != null && item is ToolChatItem && item.pendingApproval != null &&
                            row.disclosure == null && row.peerTalk == null && row.changes == null &&
                            row.cardOnly == null && row.artifactEnd == null
                        ) {
                            val pendingEventId = item.pendingApproval?.eventId
                            val ticket = requestActions.requests.firstOrNull { candidate ->
                                (candidate.event as? ApprovalRequestedEvent)?.request?.eventId == pendingEventId
                            }
                            if (ticket != null) {
                                Column(
                                    Modifier.widthIn(max = DshSpace.readingWidth).fillMaxWidth()
                                        .padding(top = 4.dp, bottom = 4.dp).testTag("chat-attached-approval"),
                                ) {
                                    InlineRequestCard(ticket, requestActions, item)
                                }
                            }
                        }
                    }
                }
            }
            itemsIndexed(backgroundTasks, key = { index, _ -> "job-notice-$index" },
                contentType = { _, _ -> "job-notice" }) { index, task ->
                TimelineRowAnchor(state, "job-notice-$index") {
                    ChatBackgroundTask(task, labels) { state.holdExpansion() }
                }
            }
            if (requestActions != null) {
                itemsIndexed(
                    orphanApprovals,
                    key = { _, ticket -> "inline-approval-${ticket.eventId}" },
                    contentType = { _, _ -> "inline-approval" },
                ) { _, ticket ->
                    Column(
                        Modifier.widthIn(max = DshSpace.readingWidth).fillMaxWidth()
                            .padding(top = DshSpace.md).testTag("chat-inline-request"),
                    ) {
                        key(ticket) { InlineRequestCard(ticket, requestActions) }
                    }
                }
                itemsIndexed(
                    questionRequests,
                    key = { _, ticket -> "inline-question-${ticket.eventId}" },
                    contentType = { _, _ -> "inline-question" },
                ) { _, ticket ->
                    Column(
                        Modifier.widthIn(max = DshSpace.readingWidth).fillMaxWidth()
                            .padding(top = DshSpace.md).testTag("chat-inline-request"),
                    ) {
                        key(ticket) { InlineRequestCard(ticket, requestActions) }
                    }
                }
                itemsIndexed(
                    requestActions.continued,
                    key = { index, continued -> "inline-continued-${continued.callId}-$index" },
                    contentType = { _, _ -> "inline-continued" },
                ) { _, continued ->
                    Column(
                        Modifier.widthIn(max = DshSpace.readingWidth).fillMaxWidth()
                            .padding(top = DshSpace.md).testTag("chat-inline-continued"),
                    ) {
                        key(continued) { InlineContinuedCard(continued, requestActions) }
                    }
                }
            }
            itemsIndexed(
                pendingPrompts,
                key = { index, prompt -> "pending-prompt-${prompt.key}-$index" },
                contentType = { _, _ -> "pending-prompt" },
            ) { _, prompt ->
                Column(
                    Modifier.widthIn(max = DshSpace.readingWidth).fillMaxWidth()
                        .padding(top = DshSpace.inTurn),
                    horizontalAlignment = Alignment.End,
                ) {
                    PendingPromptBubble(prompt = prompt, handlers = pendingHandlers, labels = labels)
                }
            }
        }
    }
}

@Composable
private fun InlineRequestCard(ticket: PendingHostRequest, actions: ChatTimelineRequestActions, tool: ToolChatItem? = null) {
    val hold = actions.onHold
    val watch = actions.watchTimeout
    val claim = actions.claimWait
    ChatRequestCard(
        request = ticket,
        strings = actions.strings,
        approvalTool = tool,
        enabled = actions.enabled,
        onQuestionEdit = { actions.onQuestionEdit(ticket) },
        onAllowForChat = actions.onAllowForChat?.let { allow -> { allow(ticket) } },
        onRespond = { outcome -> actions.onRespond(ticket, outcome) },
        draftStore = actions.draftStore,
        onHold = if (hold != null) ({ hold(ticket) }) else null,
        watchTimeout = if (watch != null) ({ listener -> watch(ticket, listener) }) else null,
        claimWait = if (claim != null) ({ listener -> claim(ticket, listener) }) else null,
        busyResetToken = actions.busyResetToken,
    )
}

@Composable
private fun InlineContinuedCard(continued: ContinuedQuestion, actions: ChatTimelineRequestActions) {
    ContinuedQuestionCard(
        question = continued,
        strings = actions.strings,
        enabled = actions.enabled,
        onAnswer = { answers -> actions.onAnswerContinued(continued, answers) },
    )
}

@Composable
private fun TurnDividerMark(style: ThemeTurnDivider, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val y = size.height / 2f
        val stroke = 1.dp.toPx()
        when (style) {
            ThemeTurnDivider.none -> Unit
            ThemeTurnDivider.hairline -> drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = stroke)
            ThemeTurnDivider.dashed -> {
                val step = 8.dp.toPx()
                val dash = 4.dp.toPx()
                var x = 0f
                while (x < size.width) {
                    drawLine(color, Offset(x, y), Offset(minOf(x + dash, size.width), y), strokeWidth = stroke)
                    x += step
                }
            }
            ThemeTurnDivider.dots -> {
                val center = size.width / 2f
                val gap = 8.dp.toPx()
                val r = 1.5.dp.toPx()
                for (dx in listOf(-gap, 0f, gap)) {
                    drawCircle(color, radius = r, center = Offset(center + dx, y))
                }
            }
            ThemeTurnDivider.fade -> {
                val brush = Brush.horizontalGradient(
                    0.0f to color.copy(alpha = 0f),
                    0.22f to color,
                    0.78f to color,
                    1.0f to color.copy(alpha = 0f),
                )
                drawLine(brush, Offset(0f, y), Offset(size.width, y), strokeWidth = stroke)
            }
        }
    }
}

internal fun timelineRowTopGapDp(
    row: TimelineRow,
    item: ChatItem?,
    previousRow: TimelineRow?,
    previousItem: ChatItem?,
    shapes: ThemeShapeSpec,
): Float {
    if (previousRow == null || previousRow.source < 0 || item == null) return 0f
    if (item is UserChatItem) {
        return if (previousItem is UserChatItem) shapes.inTurnGap.toFloat() else shapes.turnGap.toFloat()
    }
    val process = row.disclosure != null || item is ToolChatItem
    val previousProcess = previousRow.disclosure != null || previousItem is ToolChatItem
    if (process && previousProcess) return 0f
    if (row.artifactEnd != null || row.changes != null) return 12f
    return shapes.inTurnGap.toFloat()
}

private fun ChatItem.contentType(): String = when (this) {
    is UserChatItem -> "user"
    is AssistantChatItem -> "assistant"
    is ToolChatItem -> "tool"
    is NoticeChatItem -> "notice"
}

internal const val TIMELINE_TAG = "chat_timeline"
internal const val TIMELINE_ITEM_TAG = "chat_item"

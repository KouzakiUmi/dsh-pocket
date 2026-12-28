package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.Collections
import java.util.TreeMap

/// Folds session/follow frames into renderable chat items + live state.
///
/// Kotlin counterpart of `ChatTranscript` in
/// packages/dsh_client/lib/src/transcript.dart. Feed durable events, assistant
/// stream frames and approval/status host events to [apply], read [items].
class ChatTranscript(val showSyntheticUserMessages: Boolean = false) {
    private val log = TreeMap<Int, SessionLogEvent>()
    private val drafts = LinkedHashMap<String, Draft>()
    private val approvals = LinkedHashMap<String, ApprovalRequest>()
    private val questions = LinkedHashMap<String, UserQuestionRequest>()
    private var inboxByTarget: MutableMap<String, MutableList<Message>> = mutableMapOf(
        "next-turn" to ArrayList(),
        "next-step" to ArrayList(),
    )
    private var durableItems: List<ChatItem>? = null
    private var liveItems: LiveChatItems? = null
    private var draftTail: List<ChatItem>? = null
    private var durableFold: DurableFold? = null
    private val durableTail = ArrayList<SessionLogEvent>()
    private var derivedRunning: Boolean? = null
    private var runningOverride: Boolean? = null
    private var latestTitle: String? = null
    private var progressFold: NativeProgressFold? = null
    private val pulse = NativeRunPulse()
    internal val progress: NativeChatProgress get() = (progressFold ?: NativeProgressFold(projections).also {
        log.values.forEach(it::append)
        progressFold = it
    }).value.let(pulse::project)

    var header: SessionHeader? = null
        private set
    var projections: SessionProjections = SessionProjections.empty
        private set
    var cursor: Int = -1
        private set
    var hasMoreHistory: Boolean = false
        private set

    /// Latest `session/title` in the merged log wins; else the projection.
    val title: String? get() = latestTitle ?: projections.title

    val oldestSeq: Int? get() = if (log.isEmpty()) null else log.firstKey()
    val newestSeq: Int? get() = if (log.isEmpty()) null else log.lastKey()

    /// Durable log in `seq` order (snapshot of the current view).
    val events: List<SessionLogEvent> get() = log.values.toList()

    internal val eventCount: Int get() = log.size
    internal val presentedFiles: List<String> get() = currentFold().presentedFiles
    internal val artifactLog: SessionArtifactLog? get() = currentFold().artifactLog
    internal val commands: List<SessionCommandNotice> get() = currentFold().commands.snapshot()

    // Queue-confined views for fork lookup. Never retain across a transport callback.
    internal fun eventAt(seq: Int): SessionLogEvent? = log[seq]
    internal fun eventsFrom(seq: Int): Iterable<SessionLogEvent> = log.tailMap(seq).values

    /** Newest contiguous suffix without copying the complete durable log. */
    internal fun newestEvents(limit: Int): List<SessionLogEvent> {
        if (limit <= 0 || log.isEmpty()) return emptyList()
        return log.descendingMap().values.take(limit).asReversed()
    }

    val pendingApprovals: Map<String, ApprovalRequest>
        get() = if (approvals.isEmpty()) emptyMap() else approvals.toMap()

    val pendingQuestions: Map<String, UserQuestionRequest>
        get() = if (questions.isEmpty()) emptyMap() else questions.toMap()

    /// Prompts accepted by the Host but not yet in the transcript: steering
    /// (`next-step`) first, then queued (`next-turn`).
    val inbox: List<QueuedPrompt>
        get() {
            val out = ArrayList<QueuedPrompt>()
            for (m in inboxByTarget["next-step"] ?: emptyList()) out.add(QueuedPrompt(m, steering = true))
            for (m in inboxByTarget["next-turn"] ?: emptyList()) out.add(QueuedPrompt(m, steering = false))
            return out
        }

    /// Whether a turn is in progress (Host status when known, else derived).
    val running: Boolean
        get() {
            runningOverride?.let { return it }
            derivedRunning?.let { return it }
            var lastStart: Int? = null
            var lastEnd: Int? = null
            for (event in log.values) {
                if (event is TurnStartedEvent || event is StepStartedEvent) lastStart = event.seq
                if (event is TurnEndedEvent) lastEnd = event.seq
            }
            val value = lastStart != null && (lastEnd == null || lastEnd < lastStart)
            derivedRunning = value
            return value
        }

    /// Renderable rows: durable fold plus live streaming drafts at the tail.
    val items: List<ChatItem>
        get() {
            liveItems?.let { return it }
            val durable = durableItems ?: currentFold().build(approvals.values).also { durableItems = it }
            if (drafts.isEmpty()) return durable
            return LiveChatItems(durable, draftItems).also { liveItems = it }
        }

    // Sync needs the committed step keys to name drafts, but not a copy
    // of every durable row or a resolved view of every tool.
    internal val draftItems: List<ChatItem>
        get() {
            if (drafts.isEmpty()) return emptyList()
            draftTail?.let { return it }
            // A draft shares its step's row key with the message it commits to;
            // keys stay unique when a step is already committed or has more
            // than one live attempt (the latest keeps the key).
            val committedKeys = currentFold().messageKeys
            val tail = if (drafts.size == 1) {
                val draft = drafts.values.first()
                draft.items(useRowKey = draft.rowKey !in committedKeys)
            } else {
                val latest = HashMap<String, Draft>()
                for (draft in drafts.values) {
                    if (!committedKeys.contains(draft.rowKey)) latest[draft.rowKey] = draft
                }
                drafts.values.flatMap { draft ->
                    draft.items(useRowKey = latest[draft.rowKey] === draft)
                }
            }
            return Collections.unmodifiableList(tail).also { draftTail = it }
        }

    private fun invalidateLive() {
        draftTail = null
        liveItems = null
    }

    internal fun forEachRecentAssistant(limit: Int, visit: (AssistantChatItem) -> Unit) {
        currentFold().forEachRecentAssistant(limit, visit)
    }

    /** Returns the full durable count even when the draft has exhausted the
     * window. Visit newest first, stopping as soon as a row no longer fits. */
    internal fun visitDurableTail(limit: Int, accept: (ChatItem) -> Boolean): Int =
        currentFold().visitTail(approvals.values, limit, accept)

    /// Applies one follow/host event; returns true when it may have changed
    /// projection state.
    fun apply(event: DshEvent): Boolean {
        return when (event) {
            is SessionSnapshotEvent -> {
                pulse.reset(event.isResync)
                if (!event.isResync) log.clear()
                header = event.header
                projections = event.projections
                val inbox = event.projections.inboxMessages()
                inboxByTarget = mutableMapOf(
                    "next-turn" to (inbox["next-turn"] ?: emptyList()).toMutableList(),
                    "next-step" to (inbox["next-step"] ?: emptyList()).toMutableList(),
                )
                cursor = event.cursor
                if (!event.isResync) hasMoreHistory = event.hasMore
                drafts.clear()
                runningOverride = null
                for (e in event.events) log[e.seq] = e
                recomputeTitle()
                event.activeAttempt?.let { active ->
                    val draft = Draft(active.attemptId, active.turn, active.step, active.startedAfterSeq)
                    for (timed in active.chunks) draft.apply(timed.chunk)
                    draft.nextIndex = active.nextIndex
                    drafts[active.attemptId] = draft
                }
                logChanged(null)
                true
            }
            is SessionLogEvent -> {
                // The follow cursor may exceed (or trail) the loaded log after snapshots.
                val previousLast = if (log.isEmpty()) null else log.lastKey()
                val appended = previousLast == null || event.seq > previousLast
                val fresh = event.seq > cursor
                log[event.seq] = event
                if (fresh) {
                    cursor = event.seq
                    pulse.logEvent(event)
                }
                when (event) {
                    is InboxSplicedEvent -> if (fresh) spliceInbox(event)
                    is TitleChangedEvent -> recomputeTitle()
                    is TurnStartedEvent -> runningOverride = true
                    is TurnEndedEvent -> runningOverride = false
                    is AssistantMessageEvent -> {
                        drafts.values.removeIf {
                            it.turn == event.turn && it.step == event.step && it.startedAfterSeq < event.seq
                        }
                        invalidateLive()
                    }
                    is AssistantAttemptEvent -> {
                        drafts.values.removeIf {
                            it.turn == event.turn && it.step == event.step && it.startedAfterSeq < event.seq
                        }
                        invalidateLive()
                    }
                    else -> Unit
                }
                logChanged(if (appended) event else null)
                true
            }
            is AssistantStreamStarted -> {
                drafts[event.attemptId] = Draft(event.attemptId, event.turn, event.step, event.startedAfterSeq)
                invalidateLive()
                true
            }
            is AssistantChunkEvent -> {
                val draft = drafts[event.attemptId] ?: return false
                if (event.index < draft.nextIndex) return false
                pulse.chunk(event)
                draft.apply(event.chunk)
                draft.nextIndex = event.index + 1
                invalidateLive()
                true
            }
            is AssistantStreamEnded -> {
                pulse.end(event.attemptId)
                val draft = drafts[event.attemptId] ?: return false
                val seq = event.committedSeq
                if (!event.committed || (seq != null && log.containsKey(seq))) {
                    drafts.remove(event.attemptId)
                } else {
                    draft.streaming = false
                }
                invalidateLive()
                true
            }
            is ApprovalRequestedEvent -> {
                approvals[event.request.eventId] = event.request
                durableItems = null
                invalidateLive()
                true
            }
            is UserQuestionRequestedEvent -> {
                questions[event.request.eventId] = event.request
                true
            }
            is HostRequestCancelledEvent -> {
                if (approvals.remove(event.eventId) != null) {
                    durableItems = null
                    invalidateLive()
                    return true
                }
                if (questions.remove(event.eventId) != null) {
                    durableItems = null
                    invalidateLive()
                    return true
                }
                false
            }
            is SessionStatusEvent -> {
                runningOverride = event.running
                true
            }
            else -> false
        }
    }

    private fun spliceInbox(event: InboxSplicedEvent) {
        val list = (inboxByTarget[event.target] ?: ArrayList()).toMutableList()
        val start = event.start.coerceIn(0, list.size)
        val end = (start + event.removedCount).coerceIn(start, list.size)
        list.subList(start, end).clear()
        list.addAll(start, event.inserted)
        inboxByTarget[event.target] = list
    }

    /// Merges an older page from `session/events` (`beforeSeq = oldestSeq`).
    fun prependHistory(page: HistoryPage) {
        for (e in page.events) log[e.seq] = e
        hasMoreHistory = page.hasMore
        recomputeTitle()
        logChanged(null)
    }

    private fun recomputeTitle() {
        latestTitle = null
        for (e in log.values) {
            if (e is TitleChangedEvent) latestTitle = e.title
        }
    }

    private fun logChanged(appended: SessionLogEvent?) {
        if (appended == null) progressFold = null else progressFold?.append(appended)
        val affectsItems = appended == null || DurableFold.folds(appended, showSyntheticUserMessages)
        if (appended == null) {
            derivedRunning = null
            durableFold = null
            durableTail.clear()
        } else {
            // Detail timing markers advance the loaded log without rebuilding chat rows.
            if (durableFold != null && (affectsItems || appended.inSessionDetails() || appended.isCommandEvent())) {
                durableTail.add(appended)
            }
            derivedRunning?.let { current ->
                var next = current
                if (appended is TurnStartedEvent || appended is StepStartedEvent) next = true
                if (appended is TurnEndedEvent) next = false
                derivedRunning = next
            }
        }
        // An appended event the fold ignores (turn start, usage, model, title…)
        // keeps the built items, and the list: nothing shown changed.
        if (affectsItems) {
            durableItems = null
            invalidateLive()
        }
    }

    private fun currentFold(): DurableFold {
        var fold = durableFold
        if (fold == null) {
            fold = DurableFold(showSyntheticUserMessages)
            for (event in log.values) fold.apply(event)
            durableFold = fold
        } else {
            for (event in durableTail) fold.apply(event)
        }
        durableTail.clear()
        return fold
    }

    companion object {
        internal fun turnNotice(seq: Int, reason: TurnEndReason): NoticeChatItem? = when (reason.kind) {
            "completed" -> null
            "aborted" -> NoticeChatItem(seq, "aborted", "Stopped")
            "error" -> NoticeChatItem(seq, "error", reason.error?.message ?: "The turn failed", failure = reason.error)
            "max-tokens" -> NoticeChatItem(seq, "max-tokens", "Output token limit reached")
            "blocked" -> NoticeChatItem(seq, "blocked", "Turn blocked")
            "interrupted" -> NoticeChatItem(seq, "interrupted", "Interrupted (Host restarted)")
            else -> null
        }
    }
}

// -----------------------------------------------------------------------------
// Durable fold: event log -> items. Tools stay global so late results and
// approval decisions still update a row from an ended turn.
// -----------------------------------------------------------------------------

// A page needs only the display decisions. Checking individual parts
// avoids concatenating the entire text and reasoning for that projection.
internal fun AssistantMessageEvent.hasVisibleReply(): Boolean = interrupted || message.parts.any { part ->
    when (part) {
        is TextPart -> part.text.hasDartNonWhitespace()
        is ReasoningPart -> part.text.hasDartNonWhitespace()
        else -> false
    }
}

internal val AssistantMessageEvent.screenLine: Boolean get() = message.id.startsWith("screen:")

internal val AssistantMessageEvent.displayTime: Long
    get() = if (screenLine) jLong(data, "saidAtUtc") ?: time else time

private class ToolPlaceholder(val builder: ToolBuilder)

private class ApprovalAskedOwner(val callId: String, val owner: ToolBuilder?)

private class ToolBuilder(
    val callId: String,
    val name: String,
    val arguments: String,
    val seq: Int,
) {
    var phoneRunId: String? = null
    var callSeq: Int? = null
    var dispatched: Boolean = false
    var approvalAsked: Boolean = false
    var turnEnded: Boolean = false
    var approvalOutcome: ApprovalOutcome? = null
    var result: ToolResultEvent? = null

    /// The last item built, and the result it was built from: a call nothing
    /// happened to since keeps its item object.
    private var item: ToolChatItem? = null
    private var itemResult: ToolResultEvent? = null

    fun build(pending: ApprovalRequest?): ToolChatItem {
        val result = result
        val status: ToolStatus = when {
            result != null -> {
                val denied = approvalOutcome != null && approvalOutcome != ApprovalOutcome.ALLOWED_ONCE
                if (denied) ToolStatus.DENIED else if (result.isError) ToolStatus.FAILED else ToolStatus.SUCCEEDED
            }
            pending != null || (approvalAsked && approvalOutcome == null && !turnEnded) -> ToolStatus.AWAITING_APPROVAL
            turnEnded -> ToolStatus.CANCELLED
            else -> ToolStatus.RUNNING
        }
        val itemSeq = if (name == "mcp__phone__task") callSeq ?: seq else seq
        val built = item
        if (built != null &&
            built.status == status &&
            built.phoneRunId == phoneRunId &&
            built.seq == itemSeq &&
            built.callSeq == callSeq &&
            itemResult === result &&
            built.meta === result?.meta &&
            built.pendingApproval === pending &&
            built.approvalOutcome == approvalOutcome
        ) {
            return built
        }
        itemResult = result
        val updated = ToolChatItem(
            callId = callId,
            name = name,
            arguments = arguments,
            status = status,
            seq = itemSeq,
            callSeq = callSeq,
            phoneRunId = phoneRunId,
            resultParts = result?.message?.parts ?: emptyList(),
            failure = result?.failure,
            approvalOutcome = approvalOutcome,
            pendingApproval = pending,
            meta = result?.meta,
        )
        item = updated
        return updated
    }
}

private class DurableFold(private val showSyntheticUserMessages: Boolean) {
    val commands = SessionCommandFold()
    private val items = ArrayList<Any>()
    private val tools = HashMap<String, ToolBuilder>()
    private val callsBySeq = HashMap<Int, ToolBuilder>()
    private val splitCallIds = HashSet<String>()
    private val approvalCalls = HashMap<String, ApprovalAskedOwner>()
    val messageKeys = HashSet<String>()
    private val unresolved = LinkedHashSet<ToolBuilder>()
    var presentedFiles: List<String> = emptyList()
        private set
    var artifactLog: SessionArtifactLog? = null
        private set

    private fun tool(
        callId: String,
        name: String,
        arguments: String,
        seq: Int,
        start: Boolean = false,
    ): ToolBuilder {
        val previous = tools[callId]
        // An advertised call and its dispatch share a builder; a later start is a new invocation.
        if (previous != null && !(start && previous.dispatched)) return previous
        if (previous != null) splitCallIds.add(callId)
        val builder = ToolBuilder(callId, name, arguments, seq)
        tools[callId] = builder
        items.add(ToolPlaceholder(builder))
        unresolved.add(builder)
        return builder
    }

    private fun approvalOwner(callId: String): ToolBuilder? {
        if (!splitCallIds.contains(callId)) return tools[callId]
        val matching = unresolved.filter { it.callId == callId }
        return matching.singleOrNull()
    }

    fun apply(event: SessionLogEvent) {
        if (event.isCommandEvent()) commands.append(event)
        if (event.inSessionDetails()) artifactLog = SessionArtifactLog(artifactLog, event)
        when (event) {
            is UserMessageEvent -> {
                val message = event.message
                when (message.source.kind) {
                    "session-auto-resume" -> {
                        items.add(NoticeChatItem(event.seq, "session-auto-resume", ""))
                        return
                    }
                    "subagent-settled" -> {
                        val parts = message.parts.filterIsInstance<TextPart>().map { it.text }.filter { it.isNotEmpty() }
                        val summary = parts.firstOrNull()
                            ?: (jStr(message.source.raw, "summary") ?: "")
                        val body = parts.drop(1).joinToString("\n\n")
                        items.add(
                            NoticeChatItem(
                                seq = event.seq,
                                kind = "subagent-settled",
                                text = summary,
                                details = body.ifEmpty { null },
                                senderSessionId = jStr(message.source.raw, "senderSessionId"),
                            ),
                        )
                        return
                    }
                }
                if (!event.isHumanPrompt && !showSyntheticUserMessages) return
                items.add(
                    UserChatItem(
                        seq = event.seq,
                        time = event.time,
                        text = message.text,
                        images = message.parts.filterIsInstance<ImagePart>().map { it.attachment },
                        files = message.parts.filterIsInstance<FilePart>().map { it.attachment },
                        requestId = event.requestId,
                        sourceKind = message.source.kind,
                        messageId = message.id.takeIf(String::isNotBlank),
                    ),
                )
            }
            is AssistantMessageEvent -> {
                val message = event.message
                if (event.hasVisibleReply()) {
                    val rowKey = "m${event.turn}.${event.step}"
                    items.add(
                        AssistantChatItem(
                            id = "a${event.seq}",
                            rowKey = if (messageKeys.add(rowKey)) rowKey else null,
                            seq = event.seq,
                            time = event.displayTime,
                            turn = event.turn,
                            step = event.step,
                            text = message.text,
                            reasoning = message.reasoning,
                            interrupted = event.interrupted,
                            isFinalAnswer = message.isFinalAnswer,
                            screenLine = event.screenLine,
                            usage = event.usage,
                            model = message.source.model,
                            messageId = message.id.takeIf(String::isNotBlank),
                        ),
                    )
                }
                for (call in message.toolCalls) {
                    tool(call.id, call.name, call.arguments, event.seq, start = true)
                }
            }
            is ToolCallEvent -> {
                val builder = tool(event.callId, event.name, event.arguments, event.seq, start = true)
                builder.dispatched = true
                builder.callSeq = event.seq
                callsBySeq[event.seq] = builder
                if (event.name == "mcp__phone__task") builder.phoneRunId = event.phoneRunId
            }
            is ToolResultEvent -> {
                if (event.isSurfaceReplacement) return
                val referenced = event.callSeq?.let { callsBySeq[it] }
                if (referenced != null && referenced.callId != event.callId) return
                // A result whose start is paged out must not settle another call with the same provider ID.
                val current = tools[event.callId]
                if (referenced == null && (current?.phoneRunId != null || (event.callSeq != null && current != null))) {
                    return
                }
                val builder = referenced ?: tool(event.callId, "tool", "", event.seq)
                unresolved.remove(builder)
                builder.result = event
                builder.dispatched = true
            }
            is ApprovalAskedEvent -> {
                val callId = event.callId ?: return
                val owner = approvalOwner(callId)
                approvalCalls[event.approvalId] = ApprovalAskedOwner(callId, owner)
                if (owner != null) owner.approvalAsked = true
            }
            is ApprovalDecidedEvent -> {
                val asked = approvalCalls[event.approvalId] ?: return
                val owner = asked.owner ?: if (!splitCallIds.contains(asked.callId)) tools[asked.callId] else null
                if (owner != null) owner.approvalOutcome = event.outcome
            }
            is TurnEndedEvent -> {
                for (builder in unresolved) builder.turnEnded = true
                unresolved.clear()
                val notice = ChatTranscript.turnNotice(event.seq, event.reason)
                if (notice != null) items.add(notice)
            }
            is UnknownEvent -> if (event.type == "deliverables/presented") {
                val paths = event.declaredFiles()?.files?.map { it.path } ?: return
                presentedFiles = (paths + presentedFiles).distinct().take(64)
            }
            is LlmRetryEvent -> {
                val suffix = if (event.maxRetries == null) "" else "/${event.maxRetries}"
                val failure = if (event.failure == null) "" else ": ${event.failure.message}"
                items.add(
                    NoticeChatItem(
                        seq = event.seq,
                        kind = "retry",
                        text = "Retrying model request (${event.retry}$suffix)$failure",
                        failure = event.failure,
                    ),
                )
            }
            else -> Unit
        }
    }

    // Each placeholder becomes exactly one tool row. Count it toward the
    // window without building it or moving an older assistant into view.
    fun forEachRecentAssistant(limit: Int, visit: (AssistantChatItem) -> Unit) {
        for (i in maxOf(0, items.size - limit) until items.size) {
            val item = items[i]
            if (item is AssistantChatItem) visit(item)
        }
    }

    private fun pendingOwners(approvals: Collection<ApprovalRequest>): Map<ToolBuilder, ApprovalRequest> {
        if (approvals.isEmpty()) return emptyMap()
        val pendingByOwner = HashMap<ToolBuilder, ApprovalRequest>()
        for (request in approvals) {
            val callId = request.callId ?: continue
            val owner = approvalOwner(callId) ?: continue
            pendingByOwner[owner] = request
        }
        return pendingByOwner
    }

    private fun resolve(item: Any, pending: Map<ToolBuilder, ApprovalRequest>): ChatItem =
        if (item is ToolPlaceholder) item.builder.build(pending[item.builder]) else item as ChatItem

    fun visitTail(approvals: Collection<ApprovalRequest>, limit: Int, accept: (ChatItem) -> Boolean): Int {
        if (limit <= 0 || items.isEmpty()) return items.size
        val pending = pendingOwners(approvals)
        for (index in items.lastIndex downTo maxOf(0, items.size - limit)) {
            if (!accept(resolve(items[index], pending))) break
        }
        return items.size
    }

    fun build(approvals: Collection<ApprovalRequest>): List<ChatItem> {
        val pending = pendingOwners(approvals)
        return Collections.unmodifiableList(items.map { resolve(it, pending) })
    }

    companion object {
        /// Whether [apply] can change what [build] gives for [event].
        fun folds(event: SessionLogEvent, showSyntheticUserMessages: Boolean): Boolean = when (event) {
            is UserMessageEvent -> event.isHumanPrompt ||
                event.message.source.kind == "session-auto-resume" ||
                event.message.source.kind == "subagent-settled" ||
                showSyntheticUserMessages
            is AssistantMessageEvent,
            is ToolCallEvent,
            is ApprovalDecidedEvent,
            is TurnEndedEvent,
            is LlmRetryEvent -> true
            is ToolResultEvent -> !event.isSurfaceReplacement
            is ApprovalAskedEvent -> event.callId != null
            is UnknownEvent -> event.type == "deliverables/presented"
            else -> false
        }
    }
}

// -----------------------------------------------------------------------------
// Live assistant attempt draft
// -----------------------------------------------------------------------------

internal class DraftBlock(val type: String) {
    val text = StringBuilder()
    var toolId: String? = null
    var toolName: String? = null
    var finished: Part? = null
}

internal class Draft(
    val attemptId: String,
    val turn: Int,
    val step: Int,
    val startedAfterSeq: Int,
) {
    val blocks = TreeMap<Int, DraftBlock>()
    var nextIndex: Int = 0
    var streaming: Boolean = true

    val rowKey: String get() = "m$turn.$step"

    fun apply(chunk: StreamChunk) {
        when (chunk) {
            is BlockStartChunk -> blocks[chunk.blockIndex] = DraftBlock(chunk.blockType)
            is TextDeltaChunk -> {
                val block = blocks.getOrPut(chunk.blockIndex) { DraftBlock("text") }
                block.text.append(chunk.text)
            }
            is ReasoningDeltaChunk -> {
                val block = blocks.getOrPut(chunk.blockIndex) { DraftBlock("reasoning") }
                block.text.append(chunk.text)
            }
            is ToolCallDeltaChunk -> {
                val block = blocks.getOrPut(chunk.blockIndex) { DraftBlock("tool-call") }
                block.toolId = chunk.id
                if (chunk.name != null) block.toolName = chunk.name
                block.text.append(chunk.argumentsDelta)
            }
            is BlockEndChunk -> {
                blocks.getOrPut(chunk.blockIndex) { DraftBlock("unknown") }.finished = chunk.block
            }
            is FinishChunk -> streaming = false
            else -> Unit
        }
    }

    fun items(useRowKey: Boolean): List<ChatItem> {
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val tools = ArrayList<ChatItem>()
        for (block in blocks.values) {
            when (val finished = block.finished) {
                is TextPart -> {
                    text.append(finished.text)
                    continue
                }
                is ReasoningPart -> {
                    reasoning.append(finished.text)
                    continue
                }
                is ToolCallPart -> {
                    tools.add(
                        ToolChatItem(
                            callId = finished.id,
                            name = finished.name,
                            arguments = finished.arguments,
                            status = ToolStatus.RUNNING,
                        ),
                    )
                    continue
                }
                else -> Unit
            }
            when (block.type) {
                "text" -> text.append(block.text)
                "reasoning" -> reasoning.append(block.text)
                "tool-call" -> tools.add(
                    ToolChatItem(
                        callId = block.toolId ?: "$attemptId#${tools.size}",
                        name = block.toolName ?: "",
                        arguments = block.text.toString(),
                        status = ToolStatus.STREAMING,
                    ),
                )
            }
        }
        val out = ArrayList<ChatItem>()
        if (text.isNotEmpty() || reasoning.isNotEmpty()) {
            out.add(
                AssistantChatItem(
                    id = "d$attemptId",
                    rowKey = if (useRowKey) rowKey else null,
                    turn = turn,
                    step = step,
                    text = text.toString(),
                    reasoning = reasoning.toString(),
                    streaming = streaming,
                ),
            )
        }
        out.addAll(tools)
        return out
    }
}

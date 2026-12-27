package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshFeedback
import io.github.kouzakiumi.dsh_pocket.core.protocol.PendingHostRequest
import io.github.kouzakiumi.dsh_pocket.core.design.DshBeat
import io.github.kouzakiumi.dsh_pocket.nativeclient.*

/** 2.3.25 StreamTexture. Keep only an eight-character overlap, including split fences. */
internal class StreamTexture {
    private var last = -1
    private var tail = ""
    private var fences = 0
    private var ticks = 0

    fun next(text: String?): DshBeat? {
        val offset = last
        val grown = text != null && offset >= 0 && text.length >= offset && text.startsWith(tail, offset - tail.length)
        if (!grown) {
            ticks = 0
            fences = 0
        }
        last = text?.length ?: -1
        tail = text?.takeLast(8).orEmpty()
        if (text == null || grown && text.length == offset) return null
        val before = fences
        for (i in (if (grown) offset else 0) until text.length) {
            if (text[i].code != 0x60) ticks = 0 else if (++ticks == 3) fences++
        }
        return when {
            !grown -> null
            fences != before -> DshBeat.StreamBreak
            fences % 2 != 0 -> DshBeat.StreamCode
            paragraph.findAll(text, (offset - 8).coerceAtLeast(0)).any { it.range.last >= offset } -> DshBeat.StreamBreak
            else -> DshBeat.Stream
        }
    }

    private companion object {
        val paragraph = Regex("\\n[ \\t]*\\n|\\n(?:#{1,6} |[-*+] |\\d+[.)] |> )")
    }
}

internal data class ToolBeats(val started: Int, val done: Int, val failed: Int) {
    fun after(previous: ToolBeats?): DshBeat? = when {
        previous == null -> null
        failed > previous.failed -> DshBeat.ToolFail
        done > previous.done -> DshBeat.ToolDone
        started > previous.started -> DshBeat.ToolStart
        else -> null
    }
}

internal fun toolBeats(items: List<ChatItem>): ToolBeats {
    var started = 0
    var done = 0
    var failed = 0
    for (item in items.asReversed()) {
        if (item is UserChatItem) break
        if (item !is ToolChatItem) continue
        when (item.status) {
            ToolStatus.STREAMING, ToolStatus.AWAITING_APPROVAL -> continue
            ToolStatus.SUCCEEDED -> done++
            ToolStatus.FAILED -> failed++
            else -> Unit
        }
        started++
    }
    return ToolBeats(started, done, failed)
}

internal fun endBeat(kind: String, durationMs: Long?): DshBeat? = when (kind) {
    "aborted" -> null
    "completed", "max-tokens" -> if ((durationMs ?: 0) < 10_000) DshBeat.Settle else DshBeat.Success
    else -> DshBeat.Error
}

// A baseline belongs to one visible registration. Re-entering the page never replays history.
private class ReplyFeedback {
    private val texture = StreamTexture()
    private var tools: ToolBeats? = null
    private var approval: String? = null
    private var question: String? = null
    private var running = false
    private var initialized = false
    private var lastFrame: NativeChatFrame? = null
    private var start: Long? = null

    fun update(frame: NativeChatFrame, pending: List<PendingHostRequest>, local: Boolean, visible: Boolean,
               emit: (DshBeat) -> Unit) {
        val changed = lastFrame !== frame
        lastFrame = frame
        val previous = tools
        val items = frame.items
        if (changed) tools = if (frame.running) toolBeats(items) else null
        val stream = (items.lastOrNull() as? AssistantChatItem)?.takeIf { it.streaming }?.text
        if (changed) texture.next(stream)?.let { if (visible && frame.running) emit(it) }
        if (visible) tools?.after(previous)?.let(emit)
        val allow = pending.firstOrNull { it.event is ApprovalRequestedEvent }?.eventId
        val ask = pending.lastOrNull { it.event is UserQuestionRequestedEvent }?.eventId
        if (initialized && visible) {
            if (allow != null && approval != allow) emit(DshBeat.Approval)
            if (ask != null && question != ask) emit(DshBeat.Question)
            if (running && !frame.running) frame.turnEnd?.let { end ->
                endBeat(end.kind, start?.let { System.currentTimeMillis() - it })?.let(emit)
            }
        }
        initialized = true
        approval = allow
        question = ask
        running = frame.running
        start = frame.progress.turnStartedAt?.plus(if (local) 0 else frame.progress.clockSkewMs)
    }
}

@Composable
fun ChatReplyFeedback(frame: NativeChatFrame, pending: List<PendingHostRequest>, local: Boolean, visible: Boolean) {
    val host = LocalDshFeedback.current
    val effects = remember(frame.session, frame.actions) { ReplyFeedback() }
    if (frame.phase == NativeChatFrame.Phase.READY && frame.actions != null) {
        SideEffect { effects.update(frame, pending, local, visible) { host.emit(it) } }
    }
}

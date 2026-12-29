package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentAccountQuota
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentContextUsage
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentHandoff
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSubagentPage
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

sealed interface AgentPanel {
    data object Tasks : AgentPanel
    data object Lanes : AgentPanel
    data object Usage : AgentPanel
    data object Queue : AgentPanel
    class Output(val ref: AgentWorkId) : AgentPanel
    class Lane(val ref: AgentWorkId) : AgentPanel
}

/** A confirmation is single-use, including after dismissing and immediately asking again. */
sealed interface AgentAction {
    class StopTask(task: AgentTask) : AgentAction {
        val id = task.id
        val ref = task.ref
        val control = task.control
        val name = task.name
    }
    class StopLane(lane: AgentLane) : AgentAction {
        val id = lane.agentId
        val ref = lane.ref
        val control = lane.control
        val name = lane.name
    }
    class Compact(val revision: Long, val model: String?) : AgentAction
}

data class AgentActivityState(
    val attachment: AgentWorkId = AgentWorkId(),
    val inputTurn: AgentWorkId = AgentWorkId(),
    val visit: AgentWorkId = AgentWorkId(),
    val panel: AgentPanel? = null,
    val confirmation: AgentAction? = null,
    val pending: Set<AgentAction> = emptySet(),
    val failed: AgentAction? = null,
    val resent: Set<AgentWorkId> = emptySet(),
    val uncertain: Set<AgentWorkId> = emptySet(),
    /** A stop requested for one turn may continue only from that turn's own idle transition. */
    val endedInputTurn: AgentWorkId? = null,
) {
    fun stopping(ref: AgentWorkId) = pending.any {
        (it is AgentAction.StopTask && it.ref === ref) || (it is AgentAction.StopLane && it.ref === ref)
    }

    val compacting get() = pending.any { it is AgentAction.Compact }

    internal fun open(next: AgentPanel?) = copy(
        panel = next, visit = AgentWorkId(), confirmation = null, failed = null,
    )
}

private fun AgentAction.current(chat: AgentChat, dispatched: Boolean = false): Boolean = when (this) {
    is AgentAction.StopTask -> chat.capabilities.tasks &&
        chat.timeline.tasks.any { it.ref === ref && it.id == id && it.live && (dispatched || it.control === control) }
    is AgentAction.StopLane -> chat.capabilities.subagents && id != null &&
        chat.timeline.lanes.any { it.ref === ref && it.agentId == id && it.live && (dispatched || it.control === control) }
    is AgentAction.Compact -> chat.capabilities.compact && chat.capabilities.model == model &&
        chat.timeline.usage.revision == revision
}

private fun AgentAction.allowed(chat: AgentChat): Boolean {
    if (chat.key == null || chat.connection != AgentConnection.Connected || !current(chat)) return false
    val state = chat.activity
    return when (this) {
        is AgentAction.StopTask -> !state.stopping(ref) &&
            (state.panel == AgentPanel.Tasks || (state.panel as? AgentPanel.Output)?.ref === ref)
        is AgentAction.StopLane -> !state.stopping(ref) && (state.panel as? AgentPanel.Lane)?.ref === ref
        is AgentAction.Compact -> state.panel == AgentPanel.Usage && !state.compacting &&
            !chat.timeline.usage.compacting && !chat.sending && !chat.configuring
    }
}

/** Retire stale dialogs synchronously with the push, even if Compose skips an intermediate frame. */
internal fun AgentChat.reconcileActivity(old: AgentChat): AgentChat {
    if (old.connection != connection || old.key != key) return copy(activity = AgentActivityState())
    var next = activity
    val panel = next.panel
    if (panel == AgentPanel.Usage && old.timeline.usage.accountRevision != timeline.usage.accountRevision) {
        next = next.open(null)
    }
    if (panel is AgentPanel.Output && timeline.tasks.none { it.ref === panel.ref }) {
        next = next.open(AgentPanel.Tasks)
    }
    if (panel is AgentPanel.Lane && timeline.lanes.none { it.ref === panel.ref }) {
        next = next.open(AgentPanel.Lanes)
    }
    if (panel == AgentPanel.Queue && timeline.queue.isEmpty()) next = next.open(null)
    if (old.capabilities.context != capabilities.context || old.capabilities.model != capabilities.model ||
        old.capabilities.subagentHistory != capabilities.subagentHistory || old.capabilities.tasks != capabilities.tasks
    ) next = next.open(next.panel)
    if (next.confirmation?.allowed(this) == false) next = next.copy(confirmation = null)
    if (next.failed?.current(this) == false) next = next.copy(failed = null)
    if (next.pending.isNotEmpty()) {
        val remaining = next.pending.filter { it.current(this, dispatched = true) }
        if (remaining.size != next.pending.size) next = next.copy(pending = remaining.toSet())
    }
    if (next.resent.isNotEmpty() && old.timeline.queue !== timeline.queue) {
        val visible = timeline.queue.map { it.ref }.toSet()
        next = next.copy(resent = next.resent.intersect(visible), uncertain = next.uncertain.intersect(visible))
    }
    return if (next === activity) this else copy(activity = next)
}

/**
 * Bound to the same scope and channel as AgentController. Reads belong to the visible
 * panel's coroutine. A confirmed write lives until its own acknowledgement or terminal
 * event, even if the user closes the panel in the meantime.
 */
class AgentActivityController internal constructor(
    private val operations: AgentOperations,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<AgentUiState>,
    private val resend: (AgentQueued) -> Unit,
) {
    private var active = true
    internal var locallyTracked: (AgentChat, String) -> Boolean = { _, _ -> false }

    internal fun foreground(value: Boolean) {
        active = value
        if (!value) {
            cachedQuota = null
            update { it.open(null) }
        }
    }

    private fun current(shown: AgentChat): AgentChat? = state.value.chat?.takeIf {
        active && scope.isActive && it.activity.visit === shown.activity.visit && it.key == shown.key &&
            it.connection == AgentConnection.Connected && it.key != null
    }

    internal fun ownsRequest(ticket: AgentWorkId): Boolean {
        val shown = state.value.chat ?: return false
        val chat = current(shown) ?: return false
        return chat.timeline.permissions.any { it.ticket === ticket } || chat.timeline.questions.any { it.ticket === ticket }
    }

    /** Composer callbacks can outlive the frame that displayed a channel, even when the same
     * backend and session key are immediately reattached. Never apply a stale tap to the next one. */
    internal fun ownsComposer(shown: AgentChat): Boolean {
        val page = state.value
        val chat = page.chat ?: return false
        return active && scope.isActive && page.history == null && chat.draftKey == shown.draftKey &&
            chat.activity.attachment === shown.activity.attachment && chat.activity.inputTurn === shown.activity.inputTurn &&
            chat.timeline.composerQuestion?.ticket === shown.timeline.composerQuestion?.ticket
    }

    internal fun ownsStall(shown: AgentChat): Boolean {
        val warning = shown.timeline.stall ?: return false
        val chat = current(shown) ?: return false
        return ownsComposer(shown) && chat.activity.panel == null && chat.timeline.running && !chat.stopping &&
            shown.timeline.running && !shown.stopping && chat.timeline.stall === warning
    }

    internal fun canUsePalette(shown: AgentChat): Boolean {
        val latest = current(shown) ?: return false
        return ownsComposer(shown) && canRunCommand(shown) && latest.timeline.permissions.isEmpty() &&
            latest.timeline.questions.isEmpty()
    }

    internal fun canRunCommand(shown: AgentChat): Boolean {
        val chat = current(shown) ?: return false
        return chat.capabilities == shown.capabilities && chat.activity.panel == null &&
            !chat.sending && !chat.configuring && !chat.stopping && state.value.history == null
    }

    internal fun askCompact(shown: AgentChat) {
        if (!canRunCommand(shown)) return
        open(shown, AgentPanel.Usage)
        val chat = state.value.chat ?: return
        ask(chat, AgentAction.Compact(shown.timeline.usage.revision, shown.capabilities.model))
    }

    private fun update(change: (AgentActivityState) -> AgentActivityState) {
        state.update changeState@{ old ->
            val chat = old.chat ?: return@changeState old
            old.copy(chat = chat.copy(activity = change(chat.activity)))
        }
    }

    internal fun open(shown: AgentChat, panel: AgentPanel?) {
        val chat = current(shown) ?: return
        if (chat.activity.confirmation != null) return
        when (panel) {
            is AgentPanel.Output -> if (chat.timeline.tasks.none { it.ref === panel.ref }) return
            is AgentPanel.Lane -> if (chat.timeline.lanes.none { it.ref === panel.ref }) return
            AgentPanel.Queue -> if (chat.timeline.queue.isEmpty()) return
            else -> Unit
        }
        update { it.open(panel) }
    }

    internal fun ask(shown: AgentChat, action: AgentAction) {
        val chat = current(shown) ?: return
        if (chat.activity.confirmation != null || !action.allowed(chat)) return
        update { it.copy(confirmation = action, failed = null) }
    }

    internal fun decline(shown: AgentChat) {
        val chat = current(shown) ?: return
        if (chat.activity.confirmation === shown.activity.confirmation) update { it.copy(confirmation = null) }
    }

    internal fun confirm(shown: AgentChat) {
        val action = shown.activity.confirmation ?: return
        val chat = current(shown) ?: return
        val key = chat.key ?: return
        if (chat.activity.confirmation !== action || !action.allowed(chat)) return
        update { it.copy(confirmation = null, pending = it.pending + action) }
        scope.launch {
            if (action !in state.value.chat?.activity?.pending.orEmpty()) return@launch
            val accepted = try {
                when (action) {
                    is AgentAction.StopTask -> operations.stopTask(key, action.id)
                    is AgentAction.StopLane -> operations.stopSubagent(key, checkNotNull(action.id))
                    is AgentAction.Compact -> {
                        operations.compact(key)
                        true
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            val now = state.value.chat ?: return@launch
            if (!isActive || action !in now.activity.pending) return@launch
            // A positive stop receipt acknowledges dispatch. Only the stream says it ended.
            if (accepted && action !is AgentAction.Compact) return@launch
            val visible = current(shown) != null
            update {
                it.copy(
                    pending = it.pending - action,
                    failed = if (visible && !accepted && action.current(now)) action else it.failed,
                )
            }
        }
    }

    internal fun retryQueued(shown: AgentChat, item: AgentQueued) {
        val chat = current(shown) ?: return
        if (chat.activity.panel != AgentPanel.Queue || item.ref in chat.activity.resent || locallyTracked(chat, item.id) ||
            chat.timeline.queue.none { it === item && it.dropped } || item.text.isBlank() || chat.sending ||
            chat.configuring || !chat.takesInputNow
        ) return
        update { it.open(null) }
        resend(item)
    }

    internal suspend fun output(shown: AgentChat, task: AgentTask): String? {
        fun eligible(chat: AgentChat) = chat.capabilities.tasks &&
            (chat.activity.panel as? AgentPanel.Output)?.ref === task.ref &&
            chat.timeline.tasks.any { it.ref === task.ref && it.output.isEmpty() }
        return read(shown, ::eligible) { operations.taskOutput(it, task.id)?.outputTail() }
    }

    internal suspend fun context(shown: AgentChat): AgentContextUsage? = read(shown, {
        it.activity.panel == AgentPanel.Usage && it.capabilities.context &&
            it.timeline.usage.revision == shown.timeline.usage.revision
    }) { operations.contextUsage(it, full = true) }

    internal data class QuotaReading(val value: AgentAccountQuota, val updatedAt: Instant)

    private data class QuotaOwner(val attachment: AgentWorkId, val instance: String, val channel: String?, val account: Long)
    private var cachedQuota: Pair<QuotaOwner, QuotaReading>? = null

    internal fun invalidateQuota() {
        cachedQuota = null
        if (state.value.chat?.canReadQuota == true) update { if (it.panel == AgentPanel.Usage) it.open(null) else it }
    }

    internal suspend fun quota(shown: AgentChat, refresh: Boolean = false): QuotaReading? {
        val instance = shown.instanceId ?: return null
        val owner = QuotaOwner(shown.activity.attachment, instance, shown.channelName, shown.timeline.usage.accountRevision)
        val reading = read(shown, {
            it.canReadQuota && it.instanceId == instance && it.activity.attachment === shown.activity.attachment &&
                it.activity.panel == AgentPanel.Usage && it.channelName == shown.channelName &&
                it.timeline.usage.accountRevision == shown.timeline.usage.accountRevision
        }) { key ->
            // Reopening the sheet immediately should not spend another account read.
            // Expired windows and manual refresh always require a new answer.
            val now = Instant.now()
            val cached = cachedQuota?.takeIf { it.first == owner }?.second
            if (!refresh && cached != null && cached.updatedAt <= now && now < cached.updatedAt.plusSeconds(30) &&
                cached.value.buckets.none { bucket -> bucket.windows.any { window -> window.resetsAt?.let { it <= now } == true } }
            ) return@read cached
            cachedQuota = null
            val value = try {
                operations.accountQuota(key, instance)
            } catch (error: DshRemoteException) {
                AgentAccountQuota(when (error.code) {
                    "agent-backends/unknown-op", "agent-backends/unsupported" -> AgentAccountQuota.Status.Unsupported
                    "agent-backends/owner-required", "agent-backends/forbidden" -> AgentAccountQuota.Status.Denied
                    else -> AgentAccountQuota.Status.Unavailable
                })
            }
            QuotaReading(value, Instant.now())
        }
        if (reading != null && reading.value.status == AgentAccountQuota.Status.Reported) cachedQuota = owner to reading
        return reading
    }

    internal suspend fun inventory(shown: AgentChat): AgentInventory? = read(shown, {
        it.activity.attachment === shown.activity.attachment
    }) { key ->
        val data = readWhenReady({ current(shown)?.activity?.attachment === shown.activity.attachment }) {
            operations.inventory(key)
        }
        AgentInventory(key, shown.activity.attachment, data)
    }

    internal suspend fun server(
        shown: AgentChat, inventory: AgentInventory, row: AgentServer, reconnect: Boolean,
    ): Boolean = read(shown, { inventory.canManage(it, row, reconnect) }) {
        if (reconnect) operations.reconnectMcpServer(it, row.name)
        else operations.setMcpServerEnabled(it, row.name, row.disabled)
        true
    } == true

    internal suspend fun instruction(
        shown: AgentChat, inventory: AgentInventory, file: AgentInstruction,
    ): String? = read(shown, { inventory.canEdit(it, file) }) { operations.instructionFile(it, file.path) }

    internal suspend fun saveInstruction(
        shown: AgentChat, inventory: AgentInventory, file: AgentInstruction, text: String,
    ): Boolean = read(shown, { inventory.canEdit(it, file) }) {
        operations.saveInstructionFile(it, file.path, text)
        true
    } == true

    internal fun canHandoff(shown: AgentChat, target: String): Boolean {
        val chat = current(shown) ?: return false
        val page = state.value
        if (page.loading || page.listFailed || chat.sending || chat.configuring) return false
        return page.backends.singleOrNull { it.id == target }?.canTakeOver(chat.backendId) == true
    }

    internal suspend fun handoff(shown: AgentChat, target: String): AgentHandoff? =
        read(shown, { canHandoff(shown, target) }) { operations.handoff(it) }

    internal suspend fun history(shown: AgentChat, lane: AgentLane, before: AgentSubagentPage?): AgentSubagentPage? {
        val id = lane.agentId ?: return null
        return read(shown, { chat ->
            chat.capabilities.subagentHistory && (chat.activity.panel as? AgentPanel.Lane)?.ref === lane.ref &&
                chat.timeline.lanes.any { it.ref === lane.ref && it.agentId == id }
        }) { operations.subagentHistory(it, id, before) }
    }

    private suspend fun <T> read(shown: AgentChat, eligible: (AgentChat) -> Boolean, request: suspend (String) -> T): T? {
        currentCoroutineContext().ensureActive()
        val key = current(shown)?.takeIf(eligible)?.key ?: return null
        val result = request(key)
        currentCoroutineContext().ensureActive()
        return if (current(shown)?.let(eligible) == true) result else null
    }
}

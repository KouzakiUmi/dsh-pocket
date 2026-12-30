package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.chat.AgentQuotaSnapshotStore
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
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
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
    internal var quotaSnapshots: AgentQuotaSnapshotStore? = null

    internal fun foreground(value: Boolean) {
        active = value
        if (!value) {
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

    internal fun peekTaskOutput(task: AgentTask): String? {
        if (task.live) return null
        return synchronized(cacheLock) { taskOutputCache[task.ref] }
    }

    internal suspend fun output(shown: AgentChat, task: AgentTask, refresh: Boolean = false): String? {
        fun eligible(chat: AgentChat) = chat.capabilities.tasks &&
            (chat.activity.panel as? AgentPanel.Output)?.ref === task.ref &&
            chat.timeline.tasks.any { it.ref === task.ref && it.output.isEmpty() }
        if (!refresh && !task.live) {
            val cached = peekTaskOutput(task)
            if (cached != null) return if (current(shown)?.let(::eligible) == true) cached else null
        }
        val text = read(shown, ::eligible) { operations.taskOutput(it, task.id)?.outputTail() }
        if (text != null && !task.live) synchronized(cacheLock) { taskOutputCache[task.ref] = text }
        return text
    }

    internal fun peekContext(shown: AgentChat): AgentContextUsage? =
        synchronized(cacheLock) { contextCache[shown.activity.attachment to shown.timeline.usage.revision] }

    internal suspend fun context(shown: AgentChat, refresh: Boolean = false): AgentContextUsage? {
        currentCoroutineContext().ensureActive()
        val cacheKey = shown.activity.attachment to shown.timeline.usage.revision
        fun eligible(chat: AgentChat) = chat.activity.panel == AgentPanel.Usage && chat.capabilities.context &&
            chat.timeline.usage.revision == shown.timeline.usage.revision
        val key = current(shown)?.takeIf(::eligible)?.key ?: return null
        if (!refresh) {
            val cached = synchronized(cacheLock) { contextCache[cacheKey] }
            if (cached != null) return cached
        }
        val toCancel: Deferred<Result<AgentContextUsage>>?
        val flight = synchronized(cacheLock) {
            val existing = contextPending[cacheKey]
            if (existing != null && (!refresh || existing.refresh)) {
                toCancel = null
                existing
            } else {
                toCancel = existing?.deferred
                val gen = ++cacheFlightSeq
                val deferred = scope.async {
                    val outcome = try {
                        Result.success(operations.contextUsage(key, full = true))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                    val value = outcome.getOrNull()
                    if (value != null) {
                        synchronized(cacheLock) {
                            val sameFlight = contextPending[cacheKey]?.generation == gen
                            if (sameFlight && state.value.chat?.let {
                                    it.activity.attachment === cacheKey.first &&
                                        it.timeline.usage.revision == cacheKey.second &&
                                        it.capabilities.context
                                } == true
                            ) {
                                contextCache[cacheKey] = value
                            }
                        }
                    }
                    outcome
                }
                val created = CachedFlight(gen, refresh, deferred)
                contextPending[cacheKey] = created
                deferred.invokeOnCompletion {
                    synchronized(cacheLock) {
                        if (contextPending[cacheKey]?.generation == gen) contextPending.remove(cacheKey)
                    }
                }
                created
            }
        }
        toCancel?.cancel()
        val result = flight.deferred.await().getOrThrow()
        currentCoroutineContext().ensureActive()
        return if (current(shown)?.let(::eligible) == true) result else null
    }

    internal data class QuotaReading(val value: AgentAccountQuota, val updatedAt: Instant)

    private data class QuotaOwner(val attachment: AgentWorkId, val instance: String, val channel: String?, val account: Long)
    private data class QuotaFlight(val generation: Long, val refresh: Boolean, val deferred: Deferred<Result<QuotaReading>>)

    private val quotaLock = Any()
    private val quotaCache = object : LinkedHashMap<QuotaOwner, QuotaReading>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<QuotaOwner, QuotaReading>?) = size > 16
    }
    private val quotaInvalidated = mutableSetOf<QuotaOwner>()
    private val quotaPending = mutableMapOf<QuotaOwner, QuotaFlight>()
    private var quotaFlightSeq = 0L

    private fun quotaOwner(shown: AgentChat): QuotaOwner? {
        val instance = shown.instanceId ?: return null
        if (!shown.canReadQuota) return null
        return QuotaOwner(shown.activity.attachment, instance, shown.channelName, shown.timeline.usage.accountRevision)
    }

    private fun ownerActive(owner: QuotaOwner): Boolean {
        val chat = state.value.chat ?: return false
        return active && scope.isActive && chat.connection == AgentConnection.Connected &&
            chat.canReadQuota && chat.activity.attachment === owner.attachment &&
            chat.instanceId == owner.instance && chat.channelName == owner.channel &&
            chat.timeline.usage.accountRevision == owner.account
    }

    internal fun isQuotaFresh(shown: AgentChat, reading: QuotaReading, now: Instant = Instant.now()): Boolean =
        reading.value.status == AgentAccountQuota.Status.Reported &&
            reading.updatedAt <= now &&
            now < reading.updatedAt.plusSeconds(AgentQuotaSnapshotStore.TTL_SECONDS) &&
            reading.value.buckets.none { bucket ->
                bucket.windows.any { window -> window.resetsAt?.let { it <= now } == true }
            }

    internal fun peekQuota(shown: AgentChat): QuotaReading? {
        val owner = quotaOwner(shown) ?: return null
        val mem = synchronized(quotaLock) { quotaCache[owner] }
        if (mem != null) return mem
        val blocked = synchronized(quotaLock) { owner in quotaInvalidated }
        if (blocked || owner.account != 0L) return null
        return quotaSnapshots?.peek(shown.backendId, shown.channelName)
            ?.takeIf { it.value.status == AgentAccountQuota.Status.Reported }
            ?.let { QuotaReading(it.value, it.updatedAt) }
    }

    internal suspend fun loadCachedQuota(shown: AgentChat): QuotaReading? {
        peekQuota(shown)?.let { return it }
        val owner = quotaOwner(shown) ?: return null
        val blocked = synchronized(quotaLock) { owner in quotaInvalidated }
        if (blocked || owner.account != 0L) return null
        val disk = quotaSnapshots?.load(shown.backendId, shown.channelName) ?: return null
        if (disk.value.status != AgentAccountQuota.Status.Reported) return null
        return QuotaReading(disk.value, disk.updatedAt)
    }

    internal fun invalidateQuota() {
        val chat = state.value.chat
        val owner = chat?.let(::quotaOwner)
        val pending = synchronized(quotaLock) {
            quotaCache.clear()
            if (owner != null) {
                quotaInvalidated.add(owner)
                if (quotaInvalidated.size > 32) quotaInvalidated.remove(quotaInvalidated.first())
            }
            quotaFlightSeq++
            val running = quotaPending.values.toList()
            quotaPending.clear()
            running
        }
        pending.forEach { it.deferred.cancel() }
        val store = quotaSnapshots
        if (store != null && chat != null) {
            val backendId = chat.backendId
            val channel = chat.channelName
            scope.launch { store.clear(backendId, channel) }
        }
        if (chat?.canReadQuota == true) update { if (it.panel == AgentPanel.Usage) it.open(null) else it }
    }

    internal suspend fun quota(shown: AgentChat, refresh: Boolean = false): QuotaReading? {
        currentCoroutineContext().ensureActive()
        val owner = quotaOwner(shown) ?: return null
        fun eligible(chat: AgentChat) = chat.canReadQuota && chat.instanceId == owner.instance &&
            chat.activity.attachment === owner.attachment && chat.activity.panel == AgentPanel.Usage &&
            chat.channelName == owner.channel && chat.timeline.usage.accountRevision == owner.account
        val key = current(shown)?.takeIf(::eligible)?.key ?: return null
        val backendId = shown.backendId
        val channel = shown.channelName

        if (!refresh) {
            val now = Instant.now()
            val cached = synchronized(quotaLock) { quotaCache[owner] }
            if (cached != null && isQuotaFresh(shown, cached, now)) {
                return if (current(shown)?.let(::eligible) == true) cached else null
            }
            val blocked = synchronized(quotaLock) { owner in quotaInvalidated }
            val store = quotaSnapshots
            if (!blocked && owner.account == 0L && store != null) {
                val disk = store.load(backendId, channel)
                currentCoroutineContext().ensureActive()
                if (disk != null && disk.value.status == AgentAccountQuota.Status.Reported) {
                    val reading = QuotaReading(disk.value, disk.updatedAt)
                    if (isQuotaFresh(shown, reading, Instant.now())) {
                        synchronized(quotaLock) {
                            if (owner !in quotaInvalidated && ownerActive(owner)) quotaCache[owner] = reading
                        }
                        return if (current(shown)?.let(::eligible) == true) reading else null
                    }
                }
            }
        }

        val toCancel: Deferred<Result<QuotaReading>>?
        val flight = synchronized(quotaLock) {
            val existing = quotaPending[owner]
            if (existing != null && (!refresh || existing.refresh)) {
                toCancel = null
                existing
            } else {
                toCancel = existing?.deferred
                val generation = ++quotaFlightSeq
                val deferred = scope.async {
                    val outcome = try {
                        val value = try {
                            operations.accountQuota(key, owner.instance)
                        } catch (error: DshRemoteException) {
                            AgentAccountQuota(when (error.code) {
                                "agent-backends/unknown-op", "agent-backends/unsupported" -> AgentAccountQuota.Status.Unsupported
                                "agent-backends/owner-required", "agent-backends/forbidden" -> AgentAccountQuota.Status.Denied
                                else -> AgentAccountQuota.Status.Unavailable
                            })
                        }
                        Result.success(QuotaReading(value, Instant.now()))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                    val reading = outcome.getOrNull()
                    if (reading != null) {
                        val value = reading.value
                        val stillOwned = synchronized(quotaLock) {
                            val sameFlight = quotaPending[owner]?.generation == generation
                            if (sameFlight && ownerActive(owner)) {
                                when (value.status) {
                                    AgentAccountQuota.Status.Reported -> {
                                        quotaInvalidated.remove(owner)
                                        quotaCache[owner] = reading
                                    }
                                    AgentAccountQuota.Status.Api,
                                    AgentAccountQuota.Status.Denied,
                                    AgentAccountQuota.Status.SignedOut,
                                    AgentAccountQuota.Status.Auth,
                                    AgentAccountQuota.Status.Unsupported -> {
                                        quotaCache.remove(owner)
                                    }
                                    else -> Unit
                                }
                                true
                            } else {
                                false
                            }
                        }
                        if (stillOwned) {
                            when (value.status) {
                                AgentAccountQuota.Status.Reported ->
                                    scope.launch { quotaSnapshots?.save(backendId, channel, value, reading.updatedAt) }
                                AgentAccountQuota.Status.Api,
                                AgentAccountQuota.Status.Denied,
                                AgentAccountQuota.Status.SignedOut,
                                AgentAccountQuota.Status.Auth,
                                AgentAccountQuota.Status.Unsupported ->
                                    scope.launch { quotaSnapshots?.clear(backendId, channel) }
                                else -> Unit
                            }
                        }
                    }
                    outcome
                }
                val created = QuotaFlight(generation, refresh, deferred)
                quotaPending[owner] = created
                deferred.invokeOnCompletion {
                    synchronized(quotaLock) {
                        if (quotaPending[owner]?.generation == generation) quotaPending.remove(owner)
                    }
                }
                created
            }
        }
        toCancel?.cancel()
        val result = flight.deferred.await().getOrThrow()
        currentCoroutineContext().ensureActive()
        return if (current(shown)?.let(::eligible) == true) result else null
    }

    private val cacheLock = Any()
    private data class CachedFlight<T>(val generation: Long, val refresh: Boolean, val deferred: Deferred<Result<T>>)
    private var cacheFlightSeq = 0L
    private val contextCache = object : LinkedHashMap<Pair<AgentWorkId, Long>, AgentContextUsage>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<AgentWorkId, Long>, AgentContextUsage>?) = size > 16
    }
    private val contextPending = mutableMapOf<Pair<AgentWorkId, Long>, CachedFlight<AgentContextUsage>>()
    private val inventoryCache = object : LinkedHashMap<Pair<AgentWorkId, String>, AgentInventory>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<AgentWorkId, String>, AgentInventory>?) = size > 8
    }
    private val inventoryPending = mutableMapOf<Pair<AgentWorkId, String>, CachedFlight<AgentInventory>>()
    private val taskOutputCache = object : LinkedHashMap<AgentWorkId, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<AgentWorkId, String>?) = size > 16
    }
    private val laneHistoryCache = object : LinkedHashMap<AgentWorkId, AgentLaneHistory>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<AgentWorkId, AgentLaneHistory>?) = size > 16
    }

    internal fun peekLaneHistory(lane: AgentLane): AgentLaneHistory? =
        synchronized(cacheLock) { laneHistoryCache[lane.ref] }

    internal fun saveLaneHistory(lane: AgentLane, history: AgentLaneHistory) {
        synchronized(cacheLock) { laneHistoryCache[lane.ref] = history }
    }

    internal fun peekInventory(shown: AgentChat): AgentInventory? {
        val key = shown.key ?: return null
        return synchronized(cacheLock) { inventoryCache[shown.activity.attachment to key] }
    }

    private fun invalidateInventory(attachment: AgentWorkId) {
        val toCancel = synchronized(cacheLock) {
            inventoryCache.keys.removeAll { it.first === attachment }
            val matching = inventoryPending.entries.filter { it.key.first === attachment }
            matching.forEach { inventoryPending.remove(it.key) }
            matching.map { it.value.deferred }
        }
        toCancel.forEach { it.cancel() }
    }

    internal suspend fun inventory(shown: AgentChat, refresh: Boolean = false): AgentInventory? {
        currentCoroutineContext().ensureActive()
        fun eligible(chat: AgentChat) = chat.activity.attachment === shown.activity.attachment
        val key = current(shown)?.takeIf(::eligible)?.key ?: return null
        val cacheKey = shown.activity.attachment to key
        if (!refresh) {
            val cached = synchronized(cacheLock) { inventoryCache[cacheKey] }
            if (cached != null) return cached
        }
        val toCancel: Deferred<Result<AgentInventory>>?
        val flight = synchronized(cacheLock) {
            val existing = inventoryPending[cacheKey]
            if (existing != null && (!refresh || existing.refresh)) {
                toCancel = null
                existing
            } else {
                toCancel = existing?.deferred
                val gen = ++cacheFlightSeq
                val deferred = scope.async {
                    val outcome = try {
                        val data = readWhenReady({ current(shown)?.activity?.attachment === shown.activity.attachment }) {
                            operations.inventory(key)
                        }
                        Result.success(AgentInventory(key, shown.activity.attachment, data))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                    val result = outcome.getOrNull()
                    if (result != null) {
                        synchronized(cacheLock) {
                            val sameFlight = inventoryPending[cacheKey]?.generation == gen
                            if (sameFlight && state.value.chat?.activity?.attachment === cacheKey.first) {
                                inventoryCache[cacheKey] = result
                            }
                        }
                    }
                    outcome
                }
                val created = CachedFlight(gen, refresh, deferred)
                inventoryPending[cacheKey] = created
                deferred.invokeOnCompletion {
                    synchronized(cacheLock) {
                        if (inventoryPending[cacheKey]?.generation == gen) inventoryPending.remove(cacheKey)
                    }
                }
                created
            }
        }
        toCancel?.cancel()
        val result = flight.deferred.await().getOrThrow()
        currentCoroutineContext().ensureActive()
        return if (current(shown)?.let(::eligible) == true) result else null
    }

    internal suspend fun server(
        shown: AgentChat, inventory: AgentInventory, row: AgentServer, reconnect: Boolean,
    ): Boolean = (read(shown, { inventory.canManage(it, row, reconnect) }) {
        if (reconnect) operations.reconnectMcpServer(it, row.name)
        else operations.setMcpServerEnabled(it, row.name, row.disabled)
        true
    } == true).also { ok -> if (ok) invalidateInventory(shown.activity.attachment) }

    internal suspend fun instruction(
        shown: AgentChat, inventory: AgentInventory, file: AgentInstruction,
    ): String? = read(shown, { inventory.canEdit(it, file) }) { operations.instructionFile(it, file.path) }

    internal suspend fun saveInstruction(
        shown: AgentChat, inventory: AgentInventory, file: AgentInstruction, text: String,
    ): Boolean = (read(shown, { inventory.canEdit(it, file) }) {
        operations.saveInstructionFile(it, file.path, text)
        true
    } == true).also { ok -> if (ok) invalidateInventory(shown.activity.attachment) }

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
